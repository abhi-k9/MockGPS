package dev.burixon.mockgps

import org.junit.Assert.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Android 10 queues ordinary ordered broadcasts behind other apps and boot-time system receivers. */
internal fun CountDownLatch.awaitOrderedBroadcast() {
    assertTrue("Ordered control broadcast did not complete", await(75, TimeUnit.SECONDS))
}
