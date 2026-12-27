package com.example.xmu_sports_booking.local

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExecutionNotificationTest {
    @Test fun repeatedChecksUseSilentChannelSeparateFromResults() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        val result = LocalScheduler.notification(context, "测试结果")
        repeat(2) {
            val progress = LocalScheduler.executionNotification(context)
            val channel = manager.getNotificationChannel(progress.channelId)
            assertNotEquals(result.channelId, progress.channelId)
            assertNotEquals("booking_word_verification", progress.channelId)
            assertTrue(channel.importance <= NotificationManager.IMPORTANCE_LOW)
            assertNull(channel.sound)
            assertFalse(channel.shouldVibrate())
            assertFalse(channel.canShowBadge())
            assertTrue(progress.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        }
    }
}
