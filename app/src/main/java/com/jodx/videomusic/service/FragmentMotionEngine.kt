package com.jodx.videomusic.service

import android.opengl.GLES20
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil

/**
 * The engine for every GPU below OpenGL ES 3.2: motion-compensated frame
 * drawing with fragment shaders only (GLSL ES 1.00), so it runs on any phone
 * that has a GPU at all.
 *
 * It is lighter than [ComputeMotionEngine] by design:
 *
 * 1. Both frames are shrunk to a quarter of their size, luma only.
 * 2. One pass finds, for every 4x4 block of that small picture, the offset
 *    (+-4 small pixels, so +-16 real ones) at which frame B best matches
 *    frame A, by sum of absolute differences, with a small bias towards "no
 *    motion" so flat areas do not jitter. The result goes in a tiny texture:
 *    motion in red and green, how badly the best match fitted in blue.
 * 3. Drawing the frame at phase t reads A where the content was
 *    (t of the way back along the motion) and B where it will be
 *    ((1 - t) of the way forward) and mixes them by t.
 *    Where the match was poor (a scene cut, something uncovered) or the two
 *    reads disagree, it shows the nearer frame as it is rather than a ghost.
 *
 * Cost is a few million texture reads per decoded pair at 1080p, which even
 * old GPUs manage at 30 pairs a second.
 */
internal class FragmentMotionEngine : MotionEngine {

    override val name = "Fragment (GLES 2.0)"

    private var shrinkProgram: GlProgram? = null
    private var searchProgram: GlProgram? = null
    private var drawProgram: GlProgram? = null

    private var smallA: GlTextureInfo? = null
    private var smallB: GlTextureInfo? = null
    private var motion: GlTextureInfo? = null

    override fun build() {
        shrinkProgram = program(SHRINK_FRAGMENT)
        searchProgram = program(SEARCH_FRAGMENT)
        drawProgram = program(DRAW_FRAGMENT)
    }

    override fun configure(width: Int, height: Int) {
        freeTextures()
        val smallW = (width / SHRINK).coerceAtLeast(MIN_SMALL)
        val smallH = (height / SHRINK).coerceAtLeast(MIN_SMALL)
        smallA = MotionGl.texture(smallW, smallH)
        smallB = MotionGl.texture(smallW, smallH)
        motion = MotionGl.texture(smallW, smallH)
    }

    override fun prepareReference(input: GlTextureInfo) {
        shrink(input, smallA!!)
    }

    override fun estimate(current: GlTextureInfo) {
        shrink(current, smallB!!)
        val target = motion!!
        val program = searchProgram!!
        GlUtil.focusFramebufferUsingCurrentContext(target.fboId, target.width, target.height)
        program.use()
        program.setSamplerTexIdUniform("uA", smallA!!.texId, 0)
        program.setSamplerTexIdUniform("uB", smallB!!.texId, 1)
        program.setFloatsUniform("uTexel", MotionGl.texel(target))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun promoteCurrent() {
        val a = smallA
        smallA = smallB
        smallB = a
    }

    override fun compose(
        reference: GlTextureInfo,
        current: GlTextureInfo,
        target: GlTextureInfo,
        phase: Float,
        step: Float
    ) {
        val program = drawProgram!!
        GlUtil.focusFramebufferUsingCurrentContext(target.fboId, target.width, target.height)
        program.use()
        program.setSamplerTexIdUniform("uA", reference.texId, 0)
        program.setSamplerTexIdUniform("uB", current.texId, 1)
        program.setSamplerTexIdUniform("uMotion", motion!!.texId, 2)
        program.setFloatUniform("uPhase", phase.coerceIn(0f, 1f))
        program.setFloatsUniform("uTexel", MotionGl.texel(motion!!))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun forgetHistory() = Unit

    // No GPU read-back here: scene cuts are handled per pixel in the draw
    // pass, so there is nothing for the host to wait on.
    override fun requestHardness() = Unit

    override fun takeHardness(): Float = -1f

    override fun release() {
        listOf(shrinkProgram, searchProgram, drawProgram).forEach {
            try {
                it?.delete()
            } catch (ignored: GlUtil.GlException) {
            }
        }
        shrinkProgram = null
        searchProgram = null
        drawProgram = null
        freeTextures()
    }

    private fun freeTextures() {
        MotionGl.releaseQuietly(smallA)
        MotionGl.releaseQuietly(smallB)
        MotionGl.releaseQuietly(motion)
        smallA = null
        smallB = null
        motion = null
    }

    private fun shrink(source: GlTextureInfo, target: GlTextureInfo) {
        val program = shrinkProgram!!
        GlUtil.focusFramebufferUsingCurrentContext(target.fboId, target.width, target.height)
        program.use()
        program.setSamplerTexIdUniform("uTex", source.texId, 0)
        program.setFloatsUniform("uTexel", MotionGl.texel(source))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun program(fragment: String): GlProgram =
        GlProgram(VERTEX_SHADER, fragment).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }

    private companion object {
        /** The motion search runs on a picture this many times smaller. */
        const val SHRINK = 4
        const val MIN_SMALL = 16

        const val VERTEX_SHADER = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

        // Four bilinear reads at the corners of a 4x4 patch average all of it.
        const val SHRINK_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform vec2 uTexel;
varying vec2 vTexCoord;
void main() {
  vec3 w = vec3(0.299, 0.587, 0.114);
  vec2 o = uTexel * 1.0;
  float y = dot(texture2D(uTex, vTexCoord + vec2(-o.x, -o.y)).rgb, w)
          + dot(texture2D(uTex, vTexCoord + vec2( o.x, -o.y)).rgb, w)
          + dot(texture2D(uTex, vTexCoord + vec2(-o.x,  o.y)).rgb, w)
          + dot(texture2D(uTex, vTexCoord + vec2( o.x,  o.y)).rgb, w);
  gl_FragColor = vec4(vec3(y * 0.25), 1.0);
}
"""

        // 9 x 9 candidate offsets, 4 x 4 samples per block, SAD with a bias to zero motion.
        const val SEARCH_FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uA;
uniform sampler2D uB;
uniform vec2 uTexel;
varying vec2 vTexCoord;
void main() {
  float a[16];
  for (int j = 0; j < 4; j++) {
    for (int i = 0; i < 4; i++) {
      vec2 p = vTexCoord + vec2(float(i) - 1.5, float(j) - 1.5) * uTexel;
      a[j * 4 + i] = texture2D(uA, p).r;
    }
  }
  float best = 1e9;
  vec2 bestMv = vec2(0.0);
  for (int dy = -4; dy <= 4; dy++) {
    for (int dx = -4; dx <= 4; dx++) {
      vec2 mv = vec2(float(dx), float(dy));
      float sad = 0.0;
      for (int j = 0; j < 4; j++) {
        for (int i = 0; i < 4; i++) {
          vec2 p = vTexCoord + (vec2(float(i) - 1.5, float(j) - 1.5) + mv) * uTexel;
          sad += abs(a[j * 4 + i] - texture2D(uB, p).r);
        }
      }
      float cost = sad + 0.02 * length(mv);
      if (cost < best) {
        best = cost;
        bestMv = mv;
      }
    }
  }
  // Red/green: motion (-4..4 small pixels) packed to 0..1.
  // Blue: mean error per sample, 0 for a perfect match, 1 for a hopeless one.
  float err = clamp(best / 16.0 * 4.0, 0.0, 1.0);
  gl_FragColor = vec4(bestMv / 8.0 + 0.5, err, 1.0);
}
"""

        const val DRAW_FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uA;
uniform sampler2D uB;
uniform sampler2D uMotion;
uniform float uPhase;
uniform vec2 uTexel;
varying vec2 vTexCoord;
void main() {
  vec4 m = texture2D(uMotion, vTexCoord);
  // Small-picture pixels back to texture coordinates.
  vec2 mv = (m.rg - 0.5) * 8.0 * uTexel;
  vec4 a = texture2D(uA, vTexCoord - mv * uPhase);
  vec4 b = texture2D(uB, vTexCoord + mv * (1.0 - uPhase));
  vec4 nearA = texture2D(uA, vTexCoord);
  vec4 nearB = texture2D(uB, vTexCoord);
  vec4 near = uPhase < 0.5 ? nearA : nearB;

  float disagree = length(a.rgb - b.rgb);
  // A poor match or two reads that disagree means the motion is not to be
  // trusted here: fade to the nearer decoded frame instead of a ghost.
  float trust = (1.0 - smoothstep(0.35, 0.7, m.b)) * (1.0 - smoothstep(0.25, 0.5, disagree));
  gl_FragColor = mix(near, mix(a, b, uPhase), trust);
}
"""
    }
}
