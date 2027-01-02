package com.flexyboard.app.ui

import android.graphics.Insets
import android.graphics.Rect
import android.graphics.Region
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImeSurfaceInsetsTest {
    @Test fun firstLayoutReservesNavigationCaptionWhileItIsHidden() = withSurface { surface, content, contrast ->
        val navigation = WindowInsets.Type.navigationBars()
        val caption = WindowInsets.Type.captionBar()
        val tappable = WindowInsets.Type.tappableElement()
        val opening = WindowInsets.Builder()
            .setInsets(navigation, Insets.of(0, 0, 0, 63))
            .setInsetsIgnoringVisibility(navigation, Insets.of(0, 0, 0, 63))
            .setInsetsIgnoringVisibility(caption or tappable, Insets.of(0, 0, 0, 126))
            .setVisible(navigation, true)
            .build()

        surface.dispatchApplyWindowInsets(opening)
        layoutOnce(surface)
        assertEquals(426, surface.height)
        assertEquals(false, contrast.last())
        assertEquals(300, content.bottom)
        assertEquals(Rect(0, 0, 1080, 300), touchableBounds(surface))

        val shown = WindowInsets.Builder(opening)
            .setInsets(caption or tappable, Insets.of(0, 0, 0, 126))
            .setVisible(caption or tappable, true)
            .build()
        surface.dispatchApplyWindowInsets(shown)
        layoutOnce(surface)
        assertEquals(426, surface.height)
        assertEquals(Rect(0, 0, 1080, 300), touchableBounds(surface))
    }

    @Test fun sideNavigationReplacesBottomClearanceAndParentCanReserveIt() = withSurface { surface, content, contrast ->
        val navigation = WindowInsets.Type.navigationBars()
        val bottomNavigation = WindowInsets.Builder()
            .setInsetsIgnoringVisibility(navigation, Insets.of(0, 0, 0, 63))
            .build()
        surface.dispatchApplyWindowInsets(bottomNavigation)
        layoutOnce(surface)
        assertEquals(363, surface.height)

        val sideNavigation = WindowInsets.Builder()
            .setInsets(navigation, Insets.of(0, 0, 126, 0))
            .setInsetsIgnoringVisibility(navigation, Insets.of(0, 0, 126, 0))
            .setVisible(navigation, true)
            .build()
        surface.dispatchApplyWindowInsets(sideNavigation)
        layoutOnce(surface)
        assertEquals(300, surface.height)
        assertEquals(true, contrast.last())
        assertEquals(954, content.right)
        assertEquals(Rect(0, 0, 954, 300), touchableBounds(surface))

        surface.dispatchApplyWindowInsets(sideNavigation.inset(0, 0, 126, 0))
        layoutOnce(surface)
        assertEquals(1080, content.right)
        assertEquals(false, contrast.last())
        assertEquals(Rect(0, 0, 1080, 300), touchableBounds(surface))
    }

    @Test fun edgeBackGesturesKeepNavigationTransparentWithoutImeCaption() = withSurface { surface, _, contrast ->
        val insets = WindowInsets.Builder()
            .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 56))
            .setInsetsIgnoringVisibility(WindowInsets.Type.systemGestures(), Insets.of(80, 0, 80, 56))
            .build()
        surface.dispatchApplyWindowInsets(insets)
        assertEquals(false, contrast.last())
    }

    private fun withSurface(check: (ImeSurface, View, List<Boolean>) -> Unit) {
        val runner = InstrumentationRegistry.getInstrumentation()
        var result: Result<Unit>? = null
        runner.runOnMainSync {
            result = runCatching {
                val contrast = mutableListOf<Boolean>()
                val surface = ImeSurface(runner.targetContext) { contrast.add(it) }
                val content = View(runner.targetContext)
                surface.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 300))
                check(surface, content, contrast)
            }
        }
        checkNotNull(result).getOrThrow()
    }

    private fun layoutOnce(surface: ImeSurface) {
        surface.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.AT_MOST))
        surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
    }

    private fun touchableBounds(surface: ImeSurface) = Region().also(surface::setTouchableRegion).bounds
}
