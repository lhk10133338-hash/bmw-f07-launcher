package com.hyteck.bmwf07launcher

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.ui.SportClusterView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.14 (2026-12-06) — how the cluster is rasterised.
 *
 * Until v5.13 the view forced [View.LAYER_TYPE_SOFTWARE] so its needle's BlurMaskFilter glow would
 * survive, and the car unit paid for it with a full 2560×720 CPU rasterisation on every frame of a
 * needle sweep — the frame rate the user was watching. The mask filters are gone (every glow is
 * now stacked translucent strokes, which a hardware canvas draws as geometry), so the view must
 * stay on the default hardware path. This test is one line of insurance against that layer type
 * being put back for a future effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClusterRenderingTest {

    @Test
    fun theClusterDrawsOnTheHardwarePath() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        assertEquals(View.LAYER_TYPE_NONE, view.layerType)
    }
}
