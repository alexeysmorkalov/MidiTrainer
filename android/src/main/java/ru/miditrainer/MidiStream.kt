package ru.miditrainer

// MIDI packets can split one message or contain multiple messages with running status.
class MidiStream(private val emit: (Int, Int, Int, Long) -> Unit) {
    private var status = 0
    private var first = -1
    fun accept(bytes: ByteArray, offset: Int, count: Int, time: Long) {
        for (i in offset until offset + count) {
            val b = bytes[i].toInt() and 255
            when {
                b >= 248 -> continue
                b >= 128 -> {
                    first = -1
                    status = if ((b shr 4) in listOf(8,9,11)) b else 0
                }
                status == 0 -> continue
                first == -1 -> first = b
                else -> {
                    val type = status and 240
                    if (type != 176 || first == 64) {
                        emit(if (type == 144 && b == 0) status - 16 else status, first, b, time)
                    }
                    first = -1
                }
            }
        }
    }
}

internal fun midiAttack(status: Int, key: Int, value: Int, ns: Long): Attack? =
    if ((status and 0xf0) == 0x90 && value in 1..127)
        Attack(ns / 1e6, key, (status and 15) + 1, value)
    else null
