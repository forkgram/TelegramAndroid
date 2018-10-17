package org.telegram.messenger.forkgram

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Icon
import android.graphics.drawable.VectorDrawable
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.telegram.messenger.R

class NotificationIconTest {
    @Test
    fun notificationIconStaysVectorAtEveryDensity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (density in listOf(160, 240, 320, 480, 640)) {
            val drawable = context.resources.getDrawableForDensity(
                R.drawable.notification, density, context.theme
            )
            assertTrue("density $density selects $drawable", drawable is VectorDrawable)
        }
        val drawable = requireNotNull(
            Icon.createWithResource(context, R.drawable.notification).loadDrawable(context)
        )
        assertTrue(drawable is VectorDrawable)
        for (size in listOf(24, 72, 192, 384)) {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(Canvas(bitmap))
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(0, Color.alpha(bitmap.getPixel(size / 2, size / 2)))
            assertEquals(Color.WHITE, bitmap.getPixel(size / 4, size / 4))
            assertTrue((0 until size).any { x ->
                (0 until size).any { y -> Color.alpha(bitmap.getPixel(x, y)) in 1..254 }
            })
            bitmap.recycle()
        }
    }
}
