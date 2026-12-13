package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Test

/** The voice engine (sherpa-onnx) calls back into the app by looking up `invoke(float[]) */
class AlbaSinkTest {
    @Test fun sinkHasTheMethodTheEngineLooksUp() {
        val c = Class.forName("com.roadalert.Alba\$Sink", false, javaClass.classLoader)
        val m = c.getDeclaredMethod("invoke", FloatArray::class.java)
        assertEquals(Integer::class.java, m.returnType)
    }
}
