package com.hyteck.bmwf07launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.databinding.ActivitySettingsBinding
import com.hyteck.bmwf07launcher.obd.ProbeFinding
import com.hyteck.bmwf07launcher.obd.ProbeSummary
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v5.8 (2026-12-05) — the settings screen's OBD block, as it is laid out.
 *
 * The user's *\"DID 스캔 결과가 다른 로그에 밀린다\"*: the scan's summary used to be four lines in the
 * same scrolling box the poll fills every second, so it never stayed in view. The result now has
 * its own box directly above the log ([ActivitySettingsBinding.tvDidScanResult]), and the footer
 * prints the build's version instead of the v5.0 it was typed as. This walks the inflated layout
 * to hold both, and renders the screen so the arrangement can be looked at as well as asserted.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SettingsLogLayoutTest {

    private fun inflate(): ActivitySettingsBinding {
        val context: Context = ApplicationProvider.getApplicationContext()
        val themed = ContextThemeWrapper(context, R.style.Theme_BmwLauncher)
        return ActivitySettingsBinding.inflate(LayoutInflater.from(themed))
    }

    /** The pinned DID box is its own view, and it comes before the log box in the block. */
    @Test
    fun theDidBoxSitsAboveTheLog() {
        val binding = inflate()
        assertNotNull(binding.tvDidScanResult)
        assertNotNull(binding.tvObdLog)

        val order = ArrayList<View>()
        collect(binding.root, order)
        val didIndex = order.indexOf(binding.tvDidScanResult)
        val logIndex = order.indexOf(binding.tvObdLog)
        assertTrue("the DID box must be in the layout", didIndex >= 0)
        assertTrue("the log box must be in the layout", logIndex >= 0)
        assertTrue(
            "the DID box (index $didIndex) must be laid out before the log (index $logIndex)",
            didIndex < logIndex
        )
        // Both live in the same column, so the box cannot be pushed aside by the log's growth.
        val didParent = binding.tvDidScanResult.parent as ViewGroup
        val logParent = (binding.tvObdLog.parent as View).parent as ViewGroup
        assertTrue(
            "the DID box and the log must share one column",
            didParent === logParent
        )
    }

    /**
     * v5.11: the log box is its own ScrollView inside the screen's ScrollView, which is why a drag
     * inside it used to be claimed by the outer scroll. The screen's touch rule relies on this
     * nesting, so the layout must keep it.
     */
    @Test
    fun theLogBoxIsItsOwnScrollViewInsideTheScreenScroll() {
        val binding = inflate()
        var up: View? = binding.obdLogScroll.parent as? View
        var outer: ScrollView? = null
        while (up != null) {
            if (up is ScrollView) {
                outer = up
                break
            }
            up = up.parent as? View
        }
        assertNotNull("the screen's own ScrollView must sit above the log box", outer)
        assertTrue(
            "the outer scroll must not be the log box itself",
            outer !== binding.obdLogScroll
        )
    }

    /** The footer no longer carries a version typed into the XML. */
    @Test
    fun theFooterWaitsForTheBuildVersion() {
        val binding = inflate()
        assertNotNull(binding.tvVersion)
        assertEquals(
            "BMW MN-Launcher",
            binding.tvVersion.text.toString()
        )
    }

    /** A picture of the OBD block, so the arrangement can be checked by eye as well. */
    @Test
    fun renderTheObdBlock() {
        val binding = inflate()
        val width = 1280
        binding.root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        binding.root.layout(0, 0, width, binding.root.measuredHeight)

        // The OBD block sits well down the page: draw from just above its DID box.
        var top = 0
        var view: View? = binding.tvDidScanResult
        val boxTop = ArrayList<Int>()
        while (view != null) {
            boxTop.add(view.top)
            view = view.parent as? View
        }
        top = boxTop.sum()
        val height = 720
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        canvas.translate(0f, -(top - 40).toFloat())
        binding.root.draw(canvas)
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher-v5.8-Settings.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    /**
     * v5.11 — the OBD block with a real probe session in it, so the pinned box can be looked at:
     * the fuel DID's bytes and the refused `00` beside the values the probe adopted.
     */
    @Test
    fun renderTheProbeBox() {
        val binding = inflate()
        binding.tvDidScanResult.text = "마지막 DID 스캔 결과: 아직 없음\n\n" + ProbeSummary.text(
            listOf(
                ProbeFinding("ENG OIL", "DDE 7DF", 0x4402, "5A", 90, true, "2회 확인"),
                ProbeFinding("ATF", "EGS 7E1", 0x6000, "00", null, false, "0x00 → -40°C, 무효"),
                ProbeFinding("GEAR", "EGS 7E1", 0x600C, "00", 0, true, "2회 확인"),
                ProbeFinding("FUEL LEVEL", "DDE 7DF", 0x4034, "45", 69, true, "2회 확인")
            ),
            fuelRaw = "45 (69%)"
        )
        binding.tvObdLog.text = (1..9).joinToString("\n") { line ->
            "21:2$line:07  표준 PID 지원 34개 (00:OK 20:OK 40:OK 60:OK)"
        }

        val width = 1280
        binding.root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        binding.root.layout(0, 0, width, binding.root.measuredHeight)

        var top = 0
        var view: View? = binding.tvDidScanResult
        while (view != null) {
            top += view.top
            view = view.parent as? View
        }
        val bitmap = Bitmap.createBitmap(width, 760, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        canvas.translate(0f, -(top - 40).toFloat())
        binding.root.draw(canvas)
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher-v5.11-Settings-OBD.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun collect(view: View, into: MutableList<View>) {
        into.add(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) collect(view.getChildAt(index), into)
        }
    }
}
