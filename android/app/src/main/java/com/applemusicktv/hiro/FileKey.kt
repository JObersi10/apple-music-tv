package com.applemusicktv.hiro

import java.security.MessageDigest

/** Bound state-file key derivation — port of hiro/auth/file_key.py (mutation core generated). */
object FileKey {

    const val STATE_SIZE = 319
    const val TABLE_SIZE = 128

    private fun rotl8(value: Int, shift: Int): Int {
        val v = value and 0xFF
        return ((v shl (shift and 7)) or (v shr ((8 - shift) and 7))) and 0xFF
    }

    private fun wrapped(step: Int, offset: Int, size: Int): Int =
        ((step - offset).toUInt() % size.toUInt()).toInt()

    fun prepareFileKeyBuffer(
        hardwareDigest: ByteArray, prefix: ByteArray, bindingWord: UInt? = null,
    ): ByteArray {
        require(hardwareDigest.size == 20) { "hardware digest must be 20 bytes" }
        require(prefix.size <= 227) { "file-key prefix exceeds the prepared buffer capacity" }
        val prepared = AdiTables.FILE_KEY_PREPARATION_BASE.copyOf()
        for ((index, value) in hardwareDigest.withIndex()) {
            prepared[index] = ((prepared[index].toInt() and 0xFF) xor (value.toInt() and 0xFF)).toByte()
        }
        for ((index, value) in prefix.withIndex()) {
            prepared[20 + index] = ((prepared[20 + index].toInt() and 0xFF) xor (value.toInt() and 0xFF)).toByte()
        }
        if (bindingWord != null) {
            val binding = bindingWord * 0x01000193u + 0x5FD5F5E1u
            for (index in 0 until 4) {
                prepared[index] = ((prepared[index].toInt() and 0xFF) xor
                    ((binding shr (24 - 8 * index)) and 0xFFu).toInt()).toByte()
            }
        }
        return prepared
    }

    fun prepareFileKeyInput(
        hardwareDigest: ByteArray, prefix: ByteArray, bindingWord: UInt? = null,
    ): ByteArray = prepareFileKeyBuffer(hardwareDigest, prefix, bindingWord).copyOf(28 + prefix.size)

    fun assembleFileKeyMd5Message(
        hardwareDigest: ByteArray, prefix: ByteArray, reduced: ByteArray, bindingWord: UInt? = null,
    ): ByteArray {
        val message = prepareFileKeyBuffer(hardwareDigest, prefix, bindingWord)
        for (index in message.indices) {
            message[index] = ((message[index].toInt() and 0xFF) xor
                (AdiTables.FILE_KEY_INPUT_TO_HASH_MASK[index % 16].toInt() and 0xFF)).toByte()
        }
        for (index in 0 until 16) {
            message[index] = ((reduced[index].toInt() and 0xFF) xor
                (AdiTables.FILE_KEY_REDUCTION_TO_HASH_MASK[index].toInt() and 0xFF)).toByte()
        }
        return message
    }

    fun mixFileKeyState(stateIn: ByteArray, steps: Int = 1276): ByteArray {
        require(steps <= 4 * STATE_SIZE) { "file-key diffusion step count exceeds four passes" }
        val state = IntArray(stateIn.size) { stateIn[it].toInt() and 0xFF }
        for (step in 0 until steps) {
            val slot = step % STATE_SIZE
            val first = state[slot] xor rotl8(state[wrapped(step, 13, STATE_SIZE)], 3)
            val second = rotl8(state[wrapped(step, 57, STATE_SIZE)], 5)
            val third = rotl8(state[wrapped(step, 155, STATE_SIZE)], 7)
            state[slot] = (first + second - third) and 0xFF
        }
        return ByteArray(state.size) { state[it].toByte() }
    }

    fun diffuseFileKeyInput(data: ByteArray): ByteArray {
        require(data.isNotEmpty()) { "file-key diffusion needs a nonempty input" }
        val state = ByteArray(STATE_SIZE) { data[it % data.size] }
        return mixFileKeyState(state)
    }

    fun foldFileKeyBytes(data: ByteArray, values: ByteArray) {
        require(data.isNotEmpty()) { "file-key folding needs a nonempty input" }
        for ((index, value) in values.withIndex()) {
            data[index % data.size] = ((data[index % data.size].toInt() and 0xFF) xor
                (value.toInt() and 0xFF)).toByte()
        }
    }

    fun mixFileKeyInput(data: ByteArray, steps: Int = 256) {
        val size = data.size
        require(size != 0 && steps <= 256) { "invalid file-key input size or mixing step count" }
        fun d(i: Int) = data[i].toInt() and 0xFF
        for (step in 0 until steps) {
            val slot = step % size
            val first = rotl8(data[wrapped(step, 7, size)].toInt() and 0xFF, 1)
            val second = rotl8(data[wrapped(step, 37, size)].toInt() and 0xFF, 6)
            val third = rotl8(data[wrapped(step, 177, size)].toInt() and 0xFF, 5)
            data[slot] = (d(slot) xor first xor second xor third).toByte()
        }
    }

    fun deriveFileKeyDigest(
        hardwareDigest: ByteArray, prefix: ByteArray, bindingWord: UInt? = null,
    ): ByteArray {
        val prepared = prepareFileKeyInput(hardwareDigest, prefix, bindingWord)
        val initialTables = ByteArray(TABLE_SIZE) { AdiTables.FILE_KEY_INITIAL_TABLES[it].toByte() }
        val result = FileKeyGenerated.mutate(diffuseFileKeyInput(prepared), initialTables)
        val reduced = result.reduced
        fun tablesBytes(): ByteArray = ByteArray(128) { result.tables[it].toByte() }
        val tables = tablesBytes()
        foldFileKeyBytes(reduced, tables.copyOfRange(0, 64))
        foldFileKeyBytes(reduced, tables.copyOfRange(64, 128))
        foldFileKeyBytes(reduced, ByteArray(result.state.size) { result.state[it].toByte() })
        mixFileKeyInput(reduced)
        val message = assembleFileKeyMd5Message(hardwareDigest, prefix, reduced, bindingWord)
        return Crypto.md5(message)
    }
}
