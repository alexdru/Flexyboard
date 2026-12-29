package com.flexyboard.app.engine.legacy

import com.flexyboard.app.engine.Candidate

import org.json.JSONException
import org.json.JSONObject

object PredictionDecoder {
    // Verified serialized names from the original prediction model, not guessed property names.
    fun nextWords(json: String): List<Candidate> = try {
        val list = JSONObject(json).optJSONObject("highlightEventNWP")?.optJSONArray("nwp")
        if (list == null) emptyList() else (0 until list.length()).mapNotNull {
            (list.opt(it) as? String)?.takeIf(String::isNotEmpty)?.let { word -> Candidate(word, nativeIndex = it) }
        }
    } catch (_: JSONException) { emptyList() }
}
