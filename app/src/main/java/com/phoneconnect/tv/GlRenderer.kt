package com.phoneconnect.tv

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Takes the phone screen (from the VirtualDisplay) and composes a full 16:9 TV picture:
 * landscape content fills the TV, portrait content is centred over a blurred, darkened copy
 * (or black bars / zoom, depending on settings). Renders at a constant frame rate so the
 * stream stays smooth even when the phone screen is static.
 */
class GlRenderer(
    private val encoderSurface: Surface,
    private val outW: Int,
    private val outH: Int,
    private val fps: Int,
    private val portraitMode: Int, // 0 blur, 1 bars, 2 zoom
    private val landscapeFill: Boolean = true,
    private val colorMode: Int = 2, // 0 natural, 1 vivid, 2 like the phone
) {
    @Volatile private var colorM = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    @Volatile private var colorO = floatArrayOf(0f, 0f, 0f)

    /** Correction measured by [ColorCalibrator] (12 floats) so the TV gets exact BT.709 colours. */
    fun setColorCorrection(c: FloatArray?) {
        if (c == null || c.size != 12) return
        colorM = c.copyOfRange(0, 9); colorO = c.copyOfRange(9, 12)
    }

    lateinit var inputSurface: Surface
        private set

    @Volatile private var srcW = 1
    @Volatile private var srcH = 1
    @Volatile private var running = false
    @Volatile var renderedFps = 0
        private set

    private val pending = AtomicInteger(0)
    private var thread: Thread? = null
    private lateinit var surfaceTexture: SurfaceTexture
    private val frameThread = HandlerThread("pctv-frames").apply { start() }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesProgram = 0
    private var blurProgram = 0
    private var oesTex = 0
    private var fboTex = 0
    private var fbo = 0
    private val fboW = 48
    private val fboH = 27
    private val texMatrix = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private lateinit var quadPos: FloatBuffer
    private lateinit var quadTex: FloatBuffer

    fun start(sourceW: Int, sourceH: Int) {
        srcW = sourceW; srcH = sourceH
        running = true
        val ready = CountDownLatch(1)
        var error: Throwable? = null
        thread = Thread({
            try {
                setupEgl()
                setupGl()
                surfaceTexture = SurfaceTexture(oesTex)
                surfaceTexture.setDefaultBufferSize(srcW, srcH)
                surfaceTexture.setOnFrameAvailableListener({ pending.incrementAndGet() }, Handler(frameThread.looper))
                inputSurface = Surface(surfaceTexture)
            } catch (t: Throwable) {
                error = t
                ready.countDown()
                return@Thread
            }
            ready.countDown()
            loop()
            release()
        }, "pctv-gl")
        thread!!.start()
        ready.await()
        error?.let { throw it }
    }

    fun setSourceSize(w: Int, h: Int) {
        srcW = w; srcH = h
        try { surfaceTexture.setDefaultBufferSize(w, h) } catch (_: Exception) { }
    }

    fun stop() {
        running = false
        try { thread?.join(1000) } catch (_: Exception) { }
        frameThread.quitSafely()
    }

    private fun loop() {
        val frameNs = 1_000_000_000L / fps
        var next = System.nanoTime()
        var hasFrame = false
        var count = 0
        var lastStat = System.nanoTime()
        while (running) {
            var n = pending.getAndSet(0)
            while (n-- > 0) {
                try { surfaceTexture.updateTexImage() } catch (_: Exception) { }
                surfaceTexture.getTransformMatrix(texMatrix)
                hasFrame = true
            }
            if (hasFrame) {
                draw()
                // Evenly spaced timestamps (exactly 1/fps apart) so the TV can pace frames perfectly.
                EGLExt.eglPresentationTimeANDROID(display, eglSurface, next)
                EGL14.eglSwapBuffers(display, eglSurface)
                count++
            }
            val now = System.nanoTime()
            if (now - lastStat >= 1_000_000_000L) {
                renderedFps = count; count = 0; lastStat = now
            }
            next += frameNs
            val sleep = next - System.nanoTime()
            if (sleep > 0) Thread.sleep(sleep / 1_000_000, (sleep % 1_000_000).toInt())
            else next = System.nanoTime()
        }
    }

    private fun draw() {
        val sw = srcW.toFloat()
        val sh = srcH.toFloat()
        val srcAspect = sw / sh
        val outAspect = outW.toFloat() / outH

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, outW, outH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val needsFill = abs(srcAspect - outAspect) > 0.03f
        if (needsFill && portraitMode == 0 && !(srcW >= srcH && landscapeFill)) {
            // Blurred background: render "cover" into a tiny FBO, then upscale with a soft filter.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            val c = cover(srcAspect, fboW, fboH)
            GLES20.glViewport(c[0], c[1], c[2], c[3])
            drawOes(0f, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, outW, outH)
            drawBlur()
        }
        val landscape = srcW >= srcH
        val r = when {
            !needsFill -> fit(srcAspect, outW, outH)
            landscape && landscapeFill -> cover(srcAspect, outW, outH) // phone sideways: fill the whole TV
            !landscape && portraitMode == 2 -> cover(srcAspect, outW, outH)
            else -> fit(srcAspect, outW, outH)
        }
        GLES20.glViewport(r[0], r[1], r[2], r[3])
        // Sharpen a little more when the picture is enlarged (e.g. phone → 4K TV).
        val scale = r[2].toFloat() / sw
        val sharp = when { scale > 1.25f -> 0.5f; scale > 0.95f -> 0.3f; else -> 0.18f }
        drawOes(sharp, colorMode)
    }

    private fun fit(a: Float, w: Int, h: Int): IntArray {
        return if (a > w.toFloat() / h) {
            val hh = (w / a).roundToInt(); intArrayOf(0, (h - hh) / 2, w, hh)
        } else {
            val ww = (h * a).roundToInt(); intArrayOf((w - ww) / 2, 0, ww, h)
        }
    }

    private fun cover(a: Float, w: Int, h: Int): IntArray {
        return if (a > w.toFloat() / h) {
            val ww = (h * a).roundToInt(); intArrayOf((w - ww) / 2, 0, ww, h)
        } else {
            val hh = (w / a).roundToInt(); intArrayOf(0, (h - hh) / 2, w, hh)
        }
    }

    private fun drawOes(sharp: Float, mode: Int) {
        GLES20.glUseProgram(oesProgram)
        bindQuad(oesProgram, texMatrix)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(oesProgram, "sTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(oesProgram, "uTexel"), 1f / srcW, 1f / srcH)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(oesProgram, "uSharp"), sharp)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(oesProgram, "uVivid"), mode.toFloat())
        GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(oesProgram, "uCm"), 1, false, colorM, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(oesProgram, "uCo"), colorO[0], colorO[1], colorO[2])
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawBlur() {
        GLES20.glUseProgram(blurProgram)
        bindQuad(blurProgram, identity)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(blurProgram, "sTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(blurProgram, "uTexel"), 1f / fboW, 1f / fboH)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(blurProgram, "uDim"), 0.5f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun bindQuad(program: Int, m: FloatArray) {
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        val aTex = GLES20.glGetAttribLocation(program, "aTex")
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quadPos)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, quadTex)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexM"), 1, false, m, 0)
    }

    private fun setupEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142 /* EGL_RECORDABLE_ANDROID */, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) { "eglChooseConfig" }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "eglMakeCurrent" }
    }

    private fun setupGl() {
        quadPos = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        quadTex = floatBuffer(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
        // Safety net: if a GPU rejects the enhanced shader, fall back to the plain one (never breaks the stream).
        oesProgram = try { program(VS, FS_OES) } catch (e: Exception) { program(VS, FS_OES_PLAIN) }
        blurProgram = program(VS, FS_BLUR)

        val t = IntArray(2)
        GLES20.glGenTextures(2, t, 0)
        oesTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        fboTex = t[1]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, fboW, fboH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val f = IntArray(1)
        GLES20.glGenFramebuffers(1, f, 0)
        fbo = f[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        Matrix.setIdentityM(texMatrix, 0)
    }

    private fun release() {
        try { surfaceTexture.release() } catch (_: Exception) { }
        try { inputSurface.release() } catch (_: Exception) { }
        try {
            GLES20.glDeleteProgram(oesProgram); GLES20.glDeleteProgram(blurProgram)
            GLES20.glDeleteTextures(2, intArrayOf(oesTex, fboTex), 0)
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        } catch (_: Exception) { }
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, eglSurface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }
    }

    private fun floatBuffer(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(s) }
        return s
    }

    private fun program(vs: String, fs: String): Int {
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + GLES20.glGetProgramInfoLog(p) }
        return p
    }

    companion object {
        private const val VS = """
attribute vec4 aPos;
attribute vec4 aTex;
uniform mat4 uTexM;
varying vec2 vTex;
void main() {
  gl_Position = aPos;
  vTex = (uTexM * aTex).xy;
}"""
        // High precision is needed for exact pixel sampling at 1440p/4K (mediump blurs fine detail).
        private const val FS_OES = """#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 vTex;
uniform samplerExternalOES sTex;
uniform vec2 uTexel;
uniform float uSharp;
uniform float uVivid;
uniform mat3 uCm;
uniform vec3 uCo;
void main() {
  vec3 c = texture2D(sTex, vTex).rgb;
  if (uSharp > 0.0) {
    vec3 n = texture2D(sTex, vTex + vec2(uTexel.x, 0.0)).rgb
           + texture2D(sTex, vTex - vec2(uTexel.x, 0.0)).rgb
           + texture2D(sTex, vTex + vec2(0.0, uTexel.y)).rgb
           + texture2D(sTex, vTex - vec2(0.0, uTexel.y)).rgb;
    vec3 detail = c - n * 0.25;
    c = clamp(c + clamp(detail, -0.08, 0.08) * uSharp * 2.0, 0.0, 1.0);
  }
  if (uVivid > 0.0) {
    // Vibrance: lifts dull colours, leaves already-saturated colours and skin tones mostly untouched.
    // Mode 2 ("like the phone") adds the global saturation lift that phone screens apply.
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    float base = uVivid > 1.5 ? 1.14 : 1.0;
    c = mix(vec3(l), c, base + 0.28 * (1.0 - sat));
    // Gentle S-curve for depth without crushing blacks or clipping whites.
    c = clamp(c, 0.0, 1.0);
    float k = uVivid > 1.5 ? 0.11 : 0.08;
    c = c + k * (c - 0.5) * (1.0 - abs(2.0 * c - 1.0));
  }
  // Exact colours on the TV: compensates this phone's encoder colour conversion (measured once).
  c = uCm * clamp(c, 0.0, 1.0) + uCo;
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}"""
        private const val FS_OES_PLAIN = """#extension GL_OES_EGL_image_external : require
precision mediump float;
varying vec2 vTex;
uniform samplerExternalOES sTex;
void main() {
  gl_FragColor = texture2D(sTex, vTex);
}"""
        private const val FS_BLUR = """
precision mediump float;
varying vec2 vTex;
uniform sampler2D sTex;
uniform vec2 uTexel;
uniform float uDim;
void main() {
  vec4 c = vec4(0.0);
  for (int x = -2; x <= 2; x++) {
    for (int y = -2; y <= 2; y++) {
      c += texture2D(sTex, vTex + vec2(float(x), float(y)) * uTexel * 0.75);
    }
  }
  gl_FragColor = vec4(c.rgb / 25.0 * uDim, 1.0);
}"""
    }
}
