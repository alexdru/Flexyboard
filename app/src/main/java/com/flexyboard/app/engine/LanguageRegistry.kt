package com.flexyboard.app.engine

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

enum class PackAvailability { BUILT_IN, AVAILABLE, UNAVAILABLE, LICENSE_UNVERIFIED, INCOMPATIBLE }

data class LanguageSpec(
    val tag: String,
    val layout: String,
    val size: Long,
    val sha256: String,
    val nativeName: String = "",
    val script: String = "",
    val androidSubtypeId: Int = 0,
    val provenance: String = "",
    val license: String = "",
    val packVersion: String = SUPPORTED_PACK_VERSION,
    val availability: PackAvailability = PackAvailability.BUILT_IN
) {
    val nativeId: String get() = tag
}

const val SUPPORTED_PACK_VERSION = "5100.0"

object Languages {
    val all = listOf(
        LanguageSpec("en-US", "QWERTY", 3285748, "53f2681f184d55ede0e1c90e8818cb6c86e5186ab0976d55a66b656eaada1699",
            "English", "Latn", 510001, "Fleksy 11.0.0 APK", "Proprietary"),
        LanguageSpec("ru-RU", "Russian", 5774244, "b259a140f34f986f3c45825d31f81b2a566d311f91bc03506f0fba01fc166083",
            "Русский", "Cyrl", 510002, "Fleksy 5100.0 preview", "Proprietary")
    )

    fun get(tag: String): LanguageSpec = all.single { it.tag == tag }
}

enum class PackFailure { INTEGRITY, INSUFFICIENT_SPACE, STORAGE }

class PackInstallException(val failure: PackFailure) : IllegalStateException(failure.name)

/** The caller selects a trusted catalog entry. A document contributes bytes only. */
class PackStore(private val directory: File, private val source: (String) -> InputStream) {
    fun verify(file: File, spec: LanguageSpec): Boolean {
        if (!file.isFile || file.length() != spec.size) return false
        return file.inputStream().use { transfer(it, spec) }
    }

    fun verifyBundled(spec: LanguageSpec): Boolean = source(spec.tag).use { transfer(it, spec) }

    fun prepare(spec: LanguageSpec): File = locked(spec) {
        val target = File(directory, spec.tag + ".jet")
        if (verify(target, spec)) target
        else stage(spec, target, { source(spec.tag) }, {})
    }

    /** Replaces a cached pack only after the entire selected document matches the admitted bytes. */
    fun install(spec: LanguageSpec, input: () -> InputStream, checkCancelled: () -> Unit = {}): File = locked(spec) {
        stage(spec, File(directory, spec.tag + ".jet"), input, checkCancelled)
    }

    private fun stage(
        spec: LanguageSpec,
        target: File,
        open: () -> InputStream,
        checkCancelled: () -> Unit
    ): File {
        val staged = File(directory, ".${spec.tag}.staging")
        checkCancelled()
        if (directory.usableSpace < spec.size + STAGING_RESERVE) {
            throw PackInstallException(PackFailure.INSUFFICIENT_SPACE)
        }
        try {
            val matches = open().use { input ->
                FileOutputStream(staged).use { output ->
                    transfer(input, spec, output, checkCancelled).also { if (it) output.fd.sync() }
                }
            }
            if (!matches) throw PackInstallException(PackFailure.INTEGRITY)
            checkCancelled()
            if (!verify(target, spec)) Files.move(staged.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally {
            staged.delete()
        }
    }

    private fun transfer(
        input: InputStream,
        spec: LanguageSpec,
        output: FileOutputStream? = null,
        checkCancelled: () -> Unit = {}
    ): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            checkCancelled()
            val count = input.read(buffer)
            if (count < 0) break
            size += count
            if (size > spec.size) return false
            digest.update(buffer, 0, count)
            output?.write(buffer, 0, count)
        }
        return size == spec.size && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == spec.sha256
    }

    private fun <T> locked(spec: LanguageSpec, work: () -> T): T = synchronized(processLock) {
        require(spec.tag.matches(SAFE_TAG) && spec.sha256.matches(SHA256) && spec.size in 1..MAX_PACK_SIZE)
        require(spec.packVersion == SUPPORTED_PACK_VERSION)
        require(spec.availability == PackAvailability.BUILT_IN || spec.availability == PackAvailability.AVAILABLE)
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw PackInstallException(PackFailure.STORAGE)
        }
        RandomAccessFile(File(directory, ".pack.lock"), "rw").use { file ->
            file.channel.lock().use {
                val staged = File(directory, ".${spec.tag}.staging")
                if (staged.exists() && !staged.delete()) throw PackInstallException(PackFailure.STORAGE)
                work()
            }
        }
    }

    private companion object {
        val processLock = Any()
        val SAFE_TAG = Regex("[a-z]{2,3}(?:-[A-Z][a-z]{3})?-[A-Z]{2}")
        val SHA256 = Regex("[0-9a-f]{64}")
        const val MAX_PACK_SIZE = 64L * 1024 * 1024
        const val STAGING_RESERVE = 256 * 1024
    }
}

class LanguageRegistry(context: Context) {
    private val app = context.applicationContext
    private val store = PackStore(File(app.filesDir, "languages")) { tag -> app.assets.open("packs/$tag.jet") }

    fun prepare(tag: String) = store.prepare(Languages.get(tag))
    fun verifyBundled(tag: String): Boolean {
        Languages.get(tag)
        if (!com.flexyboard.app.BuildConfig.KOTLIN_ENGINE) return store.verifyBundled(Languages.get(tag))
        val hash = app.assets.open("flm/" + tag + ".sha256").bufferedReader().use { it.readLine() }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        app.assets.open("flm/" + tag + ".flm").use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == hash
    }
    fun importPinned(tag: String, input: () -> InputStream, checkCancelled: () -> Unit) =
        store.install(Languages.get(tag), input, checkCancelled)

    fun stateDirectory(tag: String): File = File(app.filesDir, "state/${Languages.get(tag).tag}").also {
        check(it.isDirectory || it.mkdirs() || it.isDirectory) { "Cannot prepare state directory" }
    }
}
