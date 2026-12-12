package com.pebbletvremote

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

// Just enough protobuf to talk to an Android TV. Messages on the wire are prefixed by their length as a varint.

class Pb {
    private val out = ByteArrayOutputStream()

    fun int(field: Int, value: Long) = apply { tag(field, 0); writeVarint(out, value) }
    fun int(field: Int, value: Int) = int(field, value.toLong())
    fun str(field: Int, value: String) = bytes(field, value.toByteArray())
    fun msg(field: Int, value: Pb) = bytes(field, value.toByteArray())

    fun bytes(field: Int, value: ByteArray) = apply {
        tag(field, 2)
        writeVarint(out, value.size.toLong())
        out.write(value)
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = writeVarint(out, ((field shl 3) or wireType).toLong())
}

/** A received message. Numbers are kept as Long, everything else (strings, bytes, sub-messages) as ByteArray. */
class PbMsg(data: ByteArray) {
    private val fields = HashMap<Int, Any>()

    init {
        val input = data.inputStream()
        while (input.available() > 0) {
            val key = readVarint(input)
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> fields[field] = readVarint(input)
                1 -> input.skip(8)
                2 -> fields[field] = ByteArray(readVarint(input).toInt()).also { DataInputStream(input).readFully(it) }
                5 -> input.skip(4)
                else -> throw IOException("Bad message from TV")
            }
        }
    }

    fun has(field: Int) = fields.containsKey(field)
    fun int(field: Int) = fields[field] as? Long ?: 0L
    fun msg(field: Int) = PbMsg(fields[field] as? ByteArray ?: ByteArray(0))
}

fun OutputStream.writeMsg(msg: Pb) {
    val body = msg.toByteArray()
    val buf = ByteArrayOutputStream()
    writeVarint(buf, body.size.toLong())
    buf.write(body)
    write(buf.toByteArray())
    flush()
}

fun InputStream.readMsg(): PbMsg {
    val body = ByteArray(readVarint(this).toInt())
    DataInputStream(this).readFully(body)
    return PbMsg(body)
}

private fun writeVarint(out: OutputStream, value: Long) {
    var v = value
    while (v and 0x7fL.inv() != 0L) {
        out.write(((v and 0x7f) or 0x80).toInt())
        v = v ushr 7
    }
    out.write(v.toInt())
}

private fun readVarint(input: InputStream): Long {
    var result = 0L
    var shift = 0
    while (true) {
        val b = input.read()
        if (b < 0) throw EOFException()
        result = result or ((b and 0x7f).toLong() shl shift)
        if (b and 0x80 == 0) return result
        shift += 7
    }
}
