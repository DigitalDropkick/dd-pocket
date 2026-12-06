package com.digitaldropkick.pocket;

import android.opengl.GLES11Ext;
import android.opengl.GLES20;

import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Draws ARCore's external camera texture. The view never reads camera pixels back from GL. */
final class CameraBackground {
    private final FloatBuffer corners = floats(-1, -1, 1, -1, -1, 1, 1, 1);
    private final FloatBuffer uv = floats(0, 0, 0, 0, 0, 0, 0, 0);
    private int program, texture, vertex, texCoord;
    private boolean mapped;

    private static FloatBuffer floats(float... values) {
        FloatBuffer buffer =
                ByteBuffer.allocateDirect(4 * values.length)
                        .order(ByteOrder.nativeOrder())
                        .asFloatBuffer();
        buffer.put(values).position(0);
        return buffer;
    }

    private static int shader(int type, String source) {
        int id = GLES20.glCreateShader(type);
        GLES20.glShaderSource(id, source);
        GLES20.glCompileShader(id);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Camera preview shader unavailable");
        return id;
    }

    int create() {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        texture = id[0];
        int target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        GLES20.glBindTexture(target, texture);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        int v =
                shader(
                        GLES20.GL_VERTEX_SHADER,
                        "attribute vec2 a,u; varying vec2 t; void main(){t=u;"
                            + " gl_Position=vec4(a,0.,1.);}");
        int f =
                shader(
                        GLES20.GL_FRAGMENT_SHADER,
                        "#extension GL_OES_EGL_image_external : require\n"
                            + "precision mediump float; uniform samplerExternalOES image; varying"
                            + " vec2 t; void main(){gl_FragColor=texture2D(image,t);}");
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, v);
        GLES20.glAttachShader(program, f);
        GLES20.glLinkProgram(program);
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, id, 0);
        if (id[0] == 0) throw new IllegalStateException("Camera preview unavailable");
        vertex = GLES20.glGetAttribLocation(program, "a");
        texCoord = GLES20.glGetAttribLocation(program, "u");
        mapped = false;
        return texture;
    }

    void draw(Frame frame) {
        if (!mapped || frame.hasDisplayGeometryChanged()) {
            corners.position(0);
            uv.position(0);
            frame.transformCoordinates2d(
                    Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                    corners,
                    Coordinates2d.TEXTURE_NORMALIZED,
                    uv);
            mapped = true;
        }
        corners.position(0);
        uv.position(0);
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glEnableVertexAttribArray(vertex);
        GLES20.glEnableVertexAttribArray(texCoord);
        GLES20.glVertexAttribPointer(vertex, 2, GLES20.GL_FLOAT, false, 0, corners);
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 0, uv);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(vertex);
        GLES20.glDisableVertexAttribArray(texCoord);
    }
}
