package tv.gen.os.avatar

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import tv.gen.os.core.Motion
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.util.IdentityHashMap
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sin

/** Hardware renderer for the procedural mesh; all geometry and shading are original to Gen. */
internal class AvatarGLRenderer(initial: AvatarConfig) : GLSurfaceView.Renderer {
    @Volatile
    private var wanted = initial.normalized()
    private var built: AvatarConfig? = null
    private var parts: List<AvatarPart> = emptyList()
    private val meshes = IdentityHashMap<AvatarMeshData, GpuMesh>()
    private var program = 0
    private var position = 0
    private var normal = 0
    private var modelHandle = 0
    private var mvpHandle = 0
    private var colorHandle = 0
    private var eyeHandle = 0
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProjection = FloatArray(16)

    fun update(config: AvatarConfig) {
        wanted = config.normalized()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Object names from a destroyed EGL context must not be deleted in the new context.
        meshes.clear()
        parts = emptyList()
        built = null
        program = 0
        createProgram()
    }

    /** Called on the GL thread before a context is destroyed or this view is detached. */
    fun delete() {
        meshes.values.forEach { it.delete() }
        meshes.clear()
        parts = emptyList()
        built = null
        if (program != 0) GLES20.glDeleteProgram(program)
        program = 0
    }

    private fun createProgram() {
        program = program()
        position = GLES20.glGetAttribLocation(program, "aPosition")
        normal = GLES20.glGetAttribLocation(program, "aNormal")
        modelHandle = GLES20.glGetUniformLocation(program, "uModel")
        mvpHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        eyeHandle = GLES20.glGetUniformLocation(program, "uEye")
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1)
        Matrix.perspectiveM(projection, 0, 42f, ratio, 0.1f, 100f)
        Matrix.setLookAtM(view, 0, 0f, 0.35f, 6.2f, 0f, 0.45f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (program == 0) createProgram()
        // One snapshot per frame: an update on the UI thread can only affect the next frame,
        // never make an old mesh look as though it already represents the new configuration.
        val requested = wanted
        if (built != requested) {
            // A style change creates fresh mesh instances; release the previous GL buffers too.
            meshes.values.forEach { it.delete() }
            meshes.clear()
            parts = AvatarMesh.build(requested)
            built = requested
        }
        val current = built ?: requested
        val background = AvatarPalette.rgb(AvatarPalette.BACKGROUND[current.background])
        GLES20.glClearColor(background[0], background[1], background[2], 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (program == 0) return
        GLES20.glUseProgram(program)
        GLES20.glUniform3f(eyeHandle, 0f, 0.35f, 6.2f)

        val seconds = if (Motion.reduced) 0f else SystemClock.uptimeMillis() / 1000f
        val root = FloatArray(16)
        Matrix.setIdentityM(root, 0)
        Matrix.translateM(root, 0, 0f, if (Motion.reduced) 0f else sin(seconds * 1.25f) * 0.025f, 0f)
        Matrix.rotateM(root, 0, if (Motion.reduced) -12f else sin(seconds * 0.42f) * 24f, 0f, 1f, 0f)

        parts.forEach { part ->
            val group = FloatArray(16)
            Matrix.setIdentityM(group, 0)
            if (part.group == AvatarMesh.HEAD) {
                Matrix.translateM(group, 0, 0f, 0.45f, 0f)
                Matrix.rotateM(group, 0, if (Motion.reduced) 0f else sin(seconds * 0.83f) * 9f, 0f, 1f, 0f)
                Matrix.rotateM(group, 0, if (Motion.reduced) 0f else sin(seconds * 0.61f) * 3f, 1f, 0f, 0f)
                Matrix.translateM(group, 0, 0f, -0.45f, 0f)
            }
            val model = FloatArray(16)
            Matrix.multiplyMM(model, 0, root, 0, group, 0)
            Matrix.translateM(model, 0, part.offset[0], part.offset[1], part.offset[2])
            Matrix.scaleM(model, 0, part.scale[0], part.scale[1], part.scale[2])
            val mvp = FloatArray(16)
            Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
            GLES20.glUniformMatrix4fv(modelHandle, 1, false, model, 0)
            GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvp, 0)
            val color = AvatarPalette.rgb(part.color)
            GLES20.glUniform3f(colorHandle, color[0], color[1], color[2])
            mesh(part.mesh).draw(position, normal)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun mesh(data: AvatarMeshData): GpuMesh = meshes[data] ?: GpuMesh(data).also { meshes[data] = it }

    private fun program(): Int {
        var vertex = 0
        var fragment = 0
        var result = 0
        try {
            vertex = shader(GLES20.GL_VERTEX_SHADER, """
                attribute vec3 aPosition;
                attribute vec3 aNormal;
                uniform mat4 uModel;
                uniform mat4 uMVPMatrix;
                varying vec3 vNormal;
                varying vec3 vWorld;
                void main() {
                    vec4 world = uModel * vec4(aPosition, 1.0);
                    vWorld = world.xyz;
                    vNormal = normalize((uModel * vec4(aNormal, 0.0)).xyz);
                    gl_Position = uMVPMatrix * vec4(aPosition, 1.0);
                }
            """.trimIndent())
            fragment = shader(GLES20.GL_FRAGMENT_SHADER, """
                precision mediump float;
                uniform vec3 uColor;
                uniform vec3 uEye;
                varying vec3 vNormal;
                varying vec3 vWorld;
                void main() {
                    vec3 n = normalize(vNormal);
                    vec3 lightDir = normalize(vec3(-0.45, 0.85, 1.0));
                    vec3 viewDir = normalize(uEye - vWorld);
                    float diffuse = max(dot(n, lightDir), 0.0);
                    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.4);
                    float specular = pow(max(dot(reflect(-lightDir, n), viewDir), 0.0), 24.0);
                    vec3 lit = uColor * (0.34 + 0.70 * diffuse) + vec3(0.15 * rim + 0.20 * specular);
                    gl_FragColor = vec4(lit, 1.0);
                }
            """.trimIndent())
            result = GLES20.glCreateProgram()
            if (result == 0) throw IllegalStateException("cannot create avatar GL program")
            GLES20.glAttachShader(result, vertex)
            GLES20.glAttachShader(result, fragment)
            GLES20.glLinkProgram(result)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, linked, 0)
            if (linked[0] == 0) throw IllegalStateException(GLES20.glGetProgramInfoLog(result))
            return result
        } catch (error: Throwable) {
            if (result != 0) GLES20.glDeleteProgram(result)
            throw error
        } finally {
            if (vertex != 0) GLES20.glDeleteShader(vertex)
            if (fragment != 0) GLES20.glDeleteShader(fragment)
        }
    }

    private fun shader(type: Int, source: String): Int {
        val result = GLES20.glCreateShader(type)
        if (result == 0) throw IllegalStateException("cannot create avatar GL shader")
        try {
            GLES20.glShaderSource(result, source)
            GLES20.glCompileShader(result)
            val compiled = IntArray(1)
            GLES20.glGetShaderiv(result, GLES20.GL_COMPILE_STATUS, compiled, 0)
            if (compiled[0] == 0) throw IllegalStateException(GLES20.glGetShaderInfoLog(result))
            return result
        } catch (error: Throwable) {
            GLES20.glDeleteShader(result)
            throw error
        }
    }

    private class GpuMesh(data: AvatarMeshData) {
        private val buffers = IntArray(2)
        private val count = data.indices.size

        init {
            GLES20.glGenBuffers(2, buffers, 0)
            val vertices = ByteBuffer.allocateDirect(data.vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            vertices.put(data.vertices).position(0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.vertices.size * 4, vertices, GLES20.GL_STATIC_DRAW)
            val indices = ByteBuffer.allocateDirect(data.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            indices.put(data.indices).position(0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, data.indices.size * 2, indices, GLES20.GL_STATIC_DRAW)
        }

        fun delete() {
            GLES20.glDeleteBuffers(2, buffers, 0)
        }

        fun draw(position: Int, normal: Int) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0])
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
            GLES20.glEnableVertexAttribArray(position)
            GLES20.glEnableVertexAttribArray(normal)
            GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, 24, 0)
            GLES20.glVertexAttribPointer(normal, 3, GLES20.GL_FLOAT, false, 24, 12)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, count, GLES20.GL_UNSIGNED_SHORT, 0)
        }
    }
}
