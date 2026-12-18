package com.flexyboard.app.ui

import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flexyboard.app.engine.Candidate
import com.flexyboard.app.engine.CandidateChannel
import com.flexyboard.app.engine.PressPosition
import com.flexyboard.app.engine.legacy.PredictionDecoder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class SuggestionStripTest {
    @Test fun matchingLabelsKeepNativeIndicesAndStaleTouchesAreDiscarded() {
        val actions = mutableListOf<Pair<Candidate, PressPosition>>()
        var owner = Any()
        val words = listOf(Candidate("same", 0, 0), Candidate("same", 1, 2))
        withStrip(actions, { owner }) { strip ->
            strip.predictions(CandidateChannel.CURRENT_WORD, words)
            val cells = centers(strip)
            assertEquals(listOf(0, 2), cells.map { it.first })
            event(strip, MotionEvent.ACTION_DOWN, cells[0].second)
            strip.predictions(CandidateChannel.CURRENT_WORD, words)
            event(strip, MotionEvent.ACTION_UP, cells[0].second)
            assertTrue(actions.isEmpty())

            event(strip, MotionEvent.ACTION_DOWN, cells[1].second)
            event(strip, MotionEvent.ACTION_UP, cells[1].second)
            assertEquals(words[1], actions.single().first)
            assertEquals(cells[1].second, actions.single().second.center.x, .1f)

            event(strip, MotionEvent.ACTION_DOWN, cells[0].second)
            owner = Any()
            event(strip, MotionEvent.ACTION_UP, cells[0].second)
            assertEquals(1, actions.size)
        }
    }

    @Test fun theRowScrollsPastFiveAndClearDropsEveryChannel() {
        val actions = mutableListOf<Pair<Candidate, PressPosition>>()
        val owner = Any()
        withStrip(actions, { owner }) { strip ->
            val candidates = (0..11).map { Candidate("long_candidate_$it", 1, it) }
            strip.predictions(CandidateChannel.CURRENT_WORD, candidates)
            val initial = centers(strip)
            assertTrue(initial.last().first < 11)
            repeat(11) {
                event(strip, MotionEvent.ACTION_DOWN, 480f)
                event(strip, MotionEvent.ACTION_MOVE, 25f)
                event(strip, MotionEvent.ACTION_UP, 25f)
            }
            assertEquals(11, centers(strip).last().first)
            assertTrue(actions.isEmpty())
            strip.suggestions(emptyList(), 0, 2)
            assertTrue(centers(strip).isEmpty())
            strip.predictions(CandidateChannel.NEXT_WORD, listOf(Candidate("next", nativeIndex = 0)))
            strip.predictions(CandidateChannel.CURRENT_WORD, listOf(Candidate("current", 0, 7)))
            assertEquals(listOf(7), centers(strip).map { it.first })
        }
    }

    @Test fun embeddedPredictionsUseOverflowTapWithoutScrollingOnSwipe() {
        val actions = mutableListOf<Pair<Candidate, PressPosition>>()
        val owner = Any()
        withStrip(actions, { owner }, pageSwipe = true) { strip ->
            strip.predictions(CandidateChannel.CURRENT_WORD,
                (0..11).map { Candidate("long_candidate_$it", 1, it) })
            val initial = centers(strip)
            event(strip, MotionEvent.ACTION_DOWN, 480f)
            event(strip, MotionEvent.ACTION_MOVE, 25f)
            event(strip, MotionEvent.ACTION_UP, 25f)
            assertEquals(initial, centers(strip))
            assertTrue(actions.isEmpty())

            val moreX = 535f
            repeat(3) {
                event(strip, MotionEvent.ACTION_DOWN, moreX)
                event(strip, MotionEvent.ACTION_UP, moreX)
            }
            assertTrue(centers(strip).last().first > initial.last().first)
            assertTrue(actions.isEmpty())
        }
    }

    @Test fun nextWordDecoderPreservesSparseNativeIndices() {
        val words = PredictionDecoder.nextWords("""{"highlightEventNWP":{"nwp":["alpha",null,"","alpha",7,"beta"]}}""")
        assertEquals(listOf(0, 3, 5), words.map { it.nativeIndex })
        assertEquals(listOf("alpha", "alpha", "beta"), words.map { it.text })
    }

    private fun withStrip(
        actions: MutableList<Pair<Candidate, PressPosition>>, owner: () -> Any,
        pageSwipe: Boolean = false,
        body: (SuggestionStrip) -> Unit
    ) {
        val runner = InstrumentationRegistry.getInstrumentation()
        var error: Throwable? = null
        runner.runOnMainSync {
            error = runCatching {
                val strip = SuggestionStrip(runner.targetContext, {}, { candidate, press -> actions += candidate to press },
                    owner, { Locale.ENGLISH }, pageSwipe)
                strip.layout(0, 0, 540, 100)
                body(strip)
            }.exceptionOrNull()
        }
        error?.let { throw it }
    }

    private fun centers(strip: SuggestionStrip): List<Pair<Int, Float>> {
        val output = StringWriter()
        strip.describeCells(PrintWriter(output))
        val pattern = Regex("index=(\\d+) center=([\\d.]+),")
        return pattern.findAll(output.toString()).map { it.groupValues[1].toInt() to it.groupValues[2].toFloat() }.toList()
    }

    private fun event(strip: SuggestionStrip, action: Int, x: Float) {
        val event = MotionEvent.obtain(1, 2, action, x, 40f, 0)
        try { strip.onTouchEvent(event) } finally { event.recycle() }
    }
}
