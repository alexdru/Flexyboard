package com.flexyboard.app.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flexyboard.app.engine.legacy.PredictionDecoder
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PredictionDecoderTest {
    @Test fun nextWordDecoderPreservesSparseNativeIndices() {
        val words = PredictionDecoder.nextWords("""{"highlightEventNWP":{"nwp":["alpha",null,"","alpha",7,"beta"]}}""")
        assertEquals(listOf(0, 3, 5), words.map { it.nativeIndex })
        assertEquals(listOf("alpha", "alpha", "beta"), words.map { it.text })
    }
}
