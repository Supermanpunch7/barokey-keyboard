package com.barokey.keyboard.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CaptureSessionTest {

    @Test
    fun imageGoesOnceAndOnlyToTheOriginalApp() {
        val file = File.createTempFile("capture", ".png")
        CaptureSession.begin("com.chat", listOf("image/*"))
        assertEquals("image/png", CaptureSession.outputMime)
        CaptureSession.setPending(file, "image/png")
        assertNull(CaptureSession.takePendingFor("com.other", listOf("image/*")))
        assertNull(CaptureSession.takePendingFor("com.chat", emptyList()))
        assertNotNull(CaptureSession.takePendingFor("com.chat", listOf("image/png")))
        assertNull(CaptureSession.takePendingFor("com.chat", listOf("image/png")))
        file.delete()
    }
}
