package com.flexyboard.app.ui

import android.content.Context
import android.os.Build
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.KeyboardSettingsStore
import com.flexyboard.app.engine.DictionaryResult
import com.flexyboard.app.engine.LanguageRegistry
import com.flexyboard.app.engine.PackInstallException
import com.flexyboard.app.engine.PackFailure
import com.flexyboard.app.engine.PersonalDictionaryStore
import com.flexyboard.app.engine.UserDictionary
import com.flexyboard.app.engine.WordOrigin
import com.flexyboard.app.engine.SwipeSensitivity
import com.flexyboard.app.ui.theme.ThemeMode
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ImeStatus { UNKNOWN, MISSING, DISABLED, ENABLED, SELECTED }
internal enum class PackStatus { CHECKING, READY, UNAVAILABLE }
internal enum class SettingsProblem { READ, WRITE, LAST_LANGUAGE, SYSTEM }

internal data class DictionaryUiState(
    val tag: String? = null,
    val entries: Map<String, WordOrigin> = emptyMap(),
    val result: DictionaryResult? = null,
    val busy: Boolean = false,
    val error: Boolean = false
)

internal enum class ImportStatus { VERIFYING, READY, INTEGRITY, INSUFFICIENT_SPACE, STORAGE, CANCELLED }

internal data class PackImportUiState(val tag: String, val status: ImportStatus)

internal data class SpellCheckerUiState(val enabled: Boolean, val label: String?, val languages: List<String>)

internal data class LocalResources(
    val english: PackStatus = PackStatus.CHECKING,
    val russian: PackStatus = PackStatus.CHECKING,
    val runtimeSupported: Boolean = true
) {
    val ready get() = runtimeSupported && english == PackStatus.READY && russian == PackStatus.READY
    fun forLanguage(tag: String) = if (tag == "ru-RU") russian else english
}

internal data class SettingsUiState(
    val settings: KeyboardSettings? = null,
    val ime: ImeStatus = ImeStatus.UNKNOWN,
    val resources: LocalResources = LocalResources(),
    val problem: SettingsProblem? = null,
    val dictionary: DictionaryUiState = DictionaryUiState(),
    val packImport: PackImportUiState? = null,
    val spellChecker: SpellCheckerUiState? = null
)

internal enum class InputToggle {
    AUTOCORRECTION, BACKSPACE_UNDO, DOUBLE_SPACE, REPEATED_PUNCTUATION, SPACE_LANGUAGE, SPACE_TYPING, DRAG_HOLD,
    WORD_LEARNING, MANUAL_WORD_ADDS, SAFER_CORRECTION
}

internal sealed interface SettingsEdit {
    class Extensions(private val change: (com.flexyboard.app.extensions.ExtensionSettings) -> com.flexyboard.app.extensions.ExtensionSettings) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.editExtensions(change)
    }

    class KeyboardStyle(private val change: (com.flexyboard.app.engine.KeyboardAppearance) -> com.flexyboard.app.engine.KeyboardAppearance) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(appearance = change(current.appearance))
    }

    class Haptics(private val change: (com.flexyboard.app.engine.HapticSettings) -> com.flexyboard.app.engine.HapticSettings) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(haptics = change(current.haptics))
    }

    fun apply(current: KeyboardSettings): KeyboardSettings

    data class Input(val toggle: InputToggle, val enabled: Boolean) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = when (toggle) {
            InputToggle.AUTOCORRECTION -> current.copy(autocorrection = enabled)
            InputToggle.BACKSPACE_UNDO -> current.copy(backspaceUndo = enabled)
            InputToggle.DOUBLE_SPACE -> current.copy(doubleSpacePunctuation = enabled)
            InputToggle.REPEATED_PUNCTUATION -> current.copy(repeatedPunctuation = enabled)
            InputToggle.SPACE_LANGUAGE -> current.copy(languageGesture = enabled)
            InputToggle.SPACE_TYPING -> current.copy(typingGesture = enabled)
            InputToggle.DRAG_HOLD -> current.copy(dragHold = enabled)
            InputToggle.WORD_LEARNING -> current.copy(wordLearning = enabled)
            InputToggle.MANUAL_WORD_ADDS -> current.copy(manualWordAdds = enabled)
            InputToggle.SAFER_CORRECTION -> current.copy(saferCorrection = enabled)
        }
    }

    data class Sensitivity(val value: SwipeSensitivity) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(swipeSensitivity = value)
    }

    data class Language(val tag: String, val enabled: Boolean) : SettingsEdit {
        override fun apply(current: KeyboardSettings): KeyboardSettings {
            val updated = if (enabled) current.enabled + tag else current.enabled - tag
            if (updated.isEmpty()) throw LastLanguageException()
            return current.copy(enabled = updated)
        }
    }

    data class ActiveLanguage(val tag: String) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.withActiveLanguage(tag) ?: current
    }

    data object ReverseLanguageOrder : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(enabled = current.enabled.reversed())
    }

    data class Theme(val mode: ThemeMode) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(themeMode = mode)
    }

    data class DynamicColor(val enabled: Boolean) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(dynamicColor = enabled)
    }

    data class LegacyAppLanguage(val language: com.flexyboard.app.engine.AppLanguage) : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(legacyAppLanguage = language)
    }

    data object CompleteOnboarding : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.copy(onboardingComplete = true)
    }

    data object ResetInput : SettingsEdit {
        override fun apply(current: KeyboardSettings) = current.resetInput()
    }
}

internal class LastLanguageException : IllegalStateException()

internal class SettingsRepository(context: Context) {
    private val app = context.applicationContext

    private val store by lazy { KeyboardSettingsStore(app) }
    private val dictionaries by lazy { PersonalDictionaryStore(app) }

    suspend fun read() = withContext(Dispatchers.IO) { store.load() }
    suspend fun edit(edit: SettingsEdit) = withContext(Dispatchers.IO) { store.update(edit::apply) }

    suspend fun words(tag: String, change: ((UserDictionary) -> DictionaryResult?)?) =
        withContext(Dispatchers.IO) {
            val dictionary = dictionaries.forLanguage(tag)
            val result = change?.invoke(dictionary)
            DictionaryUiState(tag, dictionary.entries(), result)
        }

    suspend fun importPinned(tag: String, document: Uri) = withContext(Dispatchers.IO) {
        val owner = currentCoroutineContext()
        LanguageRegistry(app).importPinned(tag, {
            app.contentResolver.openInputStream(document) ?: throw IOException("Document unavailable")
        }, owner::ensureActive)
    }

    suspend fun spellChecker(): SpellCheckerUiState? = withContext(Dispatchers.IO) {
        val services = app.getSystemService(android.view.textservice.TextServicesManager::class.java)
            ?: return@withContext null
        val checker = services.currentSpellCheckerInfo
        @Suppress("DEPRECATION")
        val languages = checker?.let { info ->
            (0 until info.subtypeCount).map { info.getSubtypeAt(it) }
                .map { it.languageTag.ifBlank { it.locale.replace('_', '-') } }
        }.orEmpty()
        SpellCheckerUiState(services.isSpellCheckerEnabled, checker?.loadLabel(app.packageManager)?.toString(),
            languages.distinct().sorted())
    }

    suspend fun checkResources(): LocalResources = withContext(Dispatchers.IO) {
        val registry = LanguageRegistry(app)
        fun check(tag: String) = try {
            if (registry.verifyBundled(tag)) PackStatus.READY else PackStatus.UNAVAILABLE
        } catch (_: IOException) {
            PackStatus.UNAVAILABLE
        }
        LocalResources(
            english = check("en-US"),
            russian = check("ru-RU"),
            runtimeSupported = com.flexyboard.app.BuildConfig.KOTLIN_ENGINE || Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a") &&
                Os.sysconf(OsConstants._SC_PAGESIZE) == 4096L
        )
    }
}

internal class SettingsViewModel(private val repository: SettingsRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(SettingsUiState())
    val state = mutableState.asStateFlow()

    private sealed interface Operation {
        data object Read : Operation
        data class Write(val edit: SettingsEdit) : Operation
        data class Words(val tag: String, val change: ((UserDictionary) -> DictionaryResult?)?) : Operation
    }

    // Keep UI mutations and disk refreshes ordered. Each edit is applied to the latest locked state.
    private val operations = Channel<Operation>(Channel.UNLIMITED)
    private var checkingResources = false
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            for (operation in operations) {
                if (operation is Operation.Words) {
                    loadWords(operation)
                    continue
                }
                try {
                    val settings = when (operation) {
                        Operation.Read -> repository.read()
                        is Operation.Write -> repository.edit(operation.edit)
                    }
                    mutableState.update { it.copy(settings = settings) }
                } catch (_: LastLanguageException) {
                    showProblem(SettingsProblem.LAST_LANGUAGE)
                } catch (_: IOException) {
                    showProblem(if (operation is Operation.Read) SettingsProblem.READ else SettingsProblem.WRITE)
                }
            }
        }
        refreshSettings()
        verifyResources()
    }

    fun refreshSettings() { operations.trySend(Operation.Read) }
    fun edit(edit: SettingsEdit) { operations.trySend(Operation.Write(edit)) }

    fun dictionary(tag: String, change: ((UserDictionary) -> DictionaryResult?)? = null) {
        if (change != null) {
            mutableState.update { it.copy(dictionary = it.dictionary.copy(busy = true, result = null, error = false)) }
        }
        operations.trySend(Operation.Words(tag, change))
    }

    private suspend fun loadWords(operation: Operation.Words) {
        mutableState.update {
            val current = it.dictionary.takeIf { state -> state.tag == operation.tag }
                ?: DictionaryUiState(tag = operation.tag)
            it.copy(dictionary = current.copy(busy = true, result = null, error = false))
        }
        try {
            val dictionary = repository.words(operation.tag, operation.change)
            mutableState.update { it.copy(dictionary = dictionary) }
        } catch (_: IOException) {
            mutableState.update { it.copy(dictionary = it.dictionary.copy(busy = false, error = true)) }
        }
    }

    fun importPinned(tag: String, document: Uri) {
        if (document.scheme != "content" || importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            mutableState.update { it.copy(packImport = PackImportUiState(tag, ImportStatus.VERIFYING)) }
            var status = ImportStatus.CANCELLED
            try {
                repository.importPinned(tag, document)
                status = ImportStatus.READY
            } catch (failure: PackInstallException) {
                status = when (failure.failure) {
                    PackFailure.INTEGRITY -> ImportStatus.INTEGRITY
                    PackFailure.INSUFFICIENT_SPACE -> ImportStatus.INSUFFICIENT_SPACE
                    PackFailure.STORAGE -> ImportStatus.STORAGE
                }
            } catch (_: IOException) {
                status = ImportStatus.STORAGE
            } catch (_: SecurityException) {
                status = ImportStatus.STORAGE
            } finally {
                mutableState.update { it.copy(packImport = PackImportUiState(tag, status)) }
            }
        }
    }

    fun cancelImport() { importJob?.cancel() }

    fun refreshSpellChecker() {
        viewModelScope.launch {
            val status = try { repository.spellChecker() } catch (_: RuntimeException) { null }
            mutableState.update { it.copy(spellChecker = status) }
        }
    }

    fun updateIme(status: ImeStatus) { mutableState.update { it.copy(ime = status) } }
    fun showProblem(problem: SettingsProblem) { mutableState.update { it.copy(problem = problem) } }
    fun dismissProblem(problem: SettingsProblem) {
        mutableState.update { if (it.problem == problem) it.copy(problem = null) else it }
    }

    fun verifyResources() {
        if (checkingResources) return
        checkingResources = true
        viewModelScope.launch {
            try {
                mutableState.update { it.copy(resources = it.resources.copy(
                    english = PackStatus.CHECKING, russian = PackStatus.CHECKING
                )) }
                val resources = repository.checkResources()
                mutableState.update { it.copy(resources = resources) }
            } finally {
                checkingResources = false
            }
        }
    }
}
