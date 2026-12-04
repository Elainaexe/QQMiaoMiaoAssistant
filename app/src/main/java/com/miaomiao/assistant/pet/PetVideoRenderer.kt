package com.miaomiao.assistant.pet

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decode one ordinary video surface; reconstruct its soft alpha on the GPU, without GIF palettes. */
internal class PetVideoRenderer(
    private val output: SurfaceTexture,
    width: Int,
    height: Int,
    private val ready: (Surface) -> Unit,
    private val failed: () -> Unit
) {
    private val thread = HandlerThread("pet-video-render").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closing = false
    private var broken = false
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var inputTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var texture = 0
    private var program = 0
    private var position = 0
    private var uv = 0
    private var matrixUniform = 0
    private var viewWidth = width
    private var viewHeight = height
    private val matrix = FloatArray(16)
    private val vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        // Position then UV, bottom-left first. SurfaceTexture's matrix handles decoder orientation/crop.
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)); position(0)
    }

    init {
        worker.post {
            if (!closing) runCatching { initialize() }.onFailure { reportFailure() }
        }
    }

    private fun initialize() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val attributes = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        window = EGL14.eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, window, window, context))
        val range = IntArray(2)
        val bits = IntArray(1)
        GLES20.glGetShaderPrecisionFormat(GLES20.GL_FRAGMENT_SHADER, GLES20.GL_HIGH_FLOAT, range, 0, bits, 0)
        val precision = if (bits[0] > 0) "highp" else "mediump"
        // Both stages must use the same varying precision, including on older GLES 2 GPUs.
        val vertex = shader(GLES20.GL_VERTEX_SHADER, VERTEX.replace("PET_PRECISION", precision))
        val fragment = shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT.replace("PET_PRECISION", precision))
        try {
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vertex); GLES20.glAttachShader(program, fragment)
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(program) }
        } finally {
            GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment)
        }
        position = GLES20.glGetAttribLocation(program, "aPosition")
        uv = GLES20.glGetAttribLocation(program, "aUv")
        matrixUniform = GLES20.glGetUniformLocation(program, "uMatrix")
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0); texture = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val input = SurfaceTexture(texture)
        inputTexture = input
        input.setDefaultBufferSize(1280, 360)
        input.setOnFrameAvailableListener({
            if (!closing && !broken) runCatching { draw() }.onFailure { reportFailure() }
        }, worker)
        inputSurface = Surface(input)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        check(EGL14.eglSwapBuffers(display, window))
        main.post { if (!closing && !broken) inputSurface?.let(ready) }
    }

    private fun shader(type: Int, text: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, text); GLES20.glCompileShader(shader)
        val success = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, success, 0)
        if (success[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error(log)
        }
        return shader
    }

    private fun draw() {
        val input = inputTexture ?: return
        input.updateTexImage(); input.getTransformMatrix(matrix)
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val scale = minOf(viewWidth / 640f, viewHeight / 360f)
        val width = (640 * scale).toInt().coerceAtLeast(1)
        val height = (360 * scale).toInt().coerceAtLeast(1)
        GLES20.glViewport((viewWidth - width) / 2, (viewHeight - height) / 2, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uVideo"), 0)
        GLES20.glUniformMatrix4fv(matrixUniform, 1, false, matrix, 0)
        vertices.position(0)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glEnableVertexAttribArray(position)
        vertices.position(2)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR && EGL14.eglSwapBuffers(display, window))
    }

    fun resize(width: Int, height: Int) {
        worker.post { viewWidth = width; viewHeight = height }
    }

    private fun reportFailure() {
        broken = true
        main.post { if (!closing) failed() }
    }

    /** Called only after the MediaPlayer is released. This renderer owns the output texture. */
    fun close() {
        if (closing) return
        closing = true
        worker.post {
            try {
                inputTexture?.setOnFrameAvailableListener(null)
                inputSurface?.release(); inputSurface = null
                inputTexture?.release(); inputTexture = null
                if (display != EGL14.EGL_NO_DISPLAY) {
                    if (program != 0) GLES20.glDeleteProgram(program)
                    if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglReleaseThread()
                    EGL14.eglTerminate(display)
                }
            } finally {
                output.release()
                thread.quitSafely()
            }
        }
    }

    companion object {
        private const val VERTEX = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            varying PET_PRECISION vec2 vUv;
            void main() { gl_Position = vec4(aPosition, 0.0, 1.0); vUv = aUv; }
        """
        private const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision PET_PRECISION float;
            uniform samplerExternalOES uVideo;
            uniform mat4 uMatrix;
            varying PET_PRECISION vec2 vUv;
            void main() {
                vec2 rgbUv = (uMatrix * vec4(vUv.x * 0.5, vUv.y, 0.0, 1.0)).xy;
                vec2 alphaUv = (uMatrix * vec4(0.5 + vUv.x * 0.5, vUv.y, 0.0, 1.0)).xy;
                vec3 rgb = texture2D(uVideo, rgbUv).rgb;
                float alpha = texture2D(uVideo, alphaUv).r;
                // TextureView's compositor expects premultiplied RGB, including soft edge pixels.
                gl_FragColor = vec4(rgb * alpha, alpha);
            }
        """
    }
}
