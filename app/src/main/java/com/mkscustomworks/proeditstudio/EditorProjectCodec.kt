package com.mkscustomworks.proeditstudio

import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

/**
 * Versioned local snapshot codec for the complete immutable editor graph.
 * The payload is stored as a string inside the existing project JSON record.
 */
object EditorProjectCodec {
    private const val PREFIX = "project-graph-v1:"

    fun encode(project: EditorProject): String {
        val bytes = ByteArrayOutputStream().use { output ->
            ObjectOutputStream(output).use { it.writeObject(project) }
            output.toByteArray()
        }
        return PREFIX + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun decode(encoded: String): EditorProject {
        require(encoded.startsWith(PREFIX)) { "Unsupported project graph format" }
        val bytes = Base64.decode(encoded.removePrefix(PREFIX), Base64.DEFAULT)
        val value = ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() }
        require(value is EditorProject) { "Invalid project graph payload" }
        return value
    }
}
