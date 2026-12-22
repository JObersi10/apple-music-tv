package com.applemusicktv.hiro

/** Hardware-hash seed expansion/mixing/digest — port of provisioning_hardware.py. */
object ProvisioningHardware {

    const val STATE_SIZE = 384

    private fun rotl8(value: Int, count: Int): Int {
        val v = value and 0xFF
        val c = count and 7
        return ((v shl c) or (v shr (8 - c))) and 0xFF
    }

    private fun mixState(state: IntArray, distanceForward: Boolean) {
        for (index in 0 until 1536) {
            val first: Int; val second: Int; val third: Int
            if (distanceForward) {
                first = state[(index - 13 % STATE_SIZE + STATE_SIZE) % STATE_SIZE]
                second = state[(index - 57 % STATE_SIZE + STATE_SIZE) % STATE_SIZE]
                third = state[(index - 155 % STATE_SIZE + STATE_SIZE) % STATE_SIZE]
            } else {
                first = state[((index - 13).toUInt() % STATE_SIZE.toUInt()).toInt()]
                second = state[((index - 57).toUInt() % STATE_SIZE.toUInt()).toInt()]
                third = state[((index - 155).toUInt() % STATE_SIZE.toUInt()).toInt()]
            }
            val slot = index % STATE_SIZE
            var value = state[slot]
            value = ((value xor rotl8(first, 3)) + rotl8(second, 5) - rotl8(third, 7)) and 0xFF
            state[slot] = value
        }
    }

    fun makeProvisioningHardwareSeed(hardwareHash: ByteArray, parameters: ByteArray): ByteArray {
        require(hardwareHash.size == 20 && parameters.size == 128) {
            "expected a 20-byte hardware hash and 128 parameters"
        }
        fun hh(i: Int) = hardwareHash[i].toInt() and 0xFF
        var lengthSum = 43
        for (index in 0 until 146) {
            lengthSum = (lengthSum + 14 * (hh(index % 20) % 177)) % 177
        }
        val output = ByteArray(80 + lengthSum) { 0xE5.toByte() }
        val state = IntArray(STATE_SIZE) { hh(it % 20) }
        mixState(state, true)
        val adjustedState = ProvisioningAdjust.adjustHardwareSeed(state, output, parameters)
        val size = output.size
        for (index in 0 until STATE_SIZE) {
            output[index % size] = ((output[index % size].toInt() and 0xFF) xor adjustedState[index]).toByte()
        }
        for (index in 0 until 256) {
            val first = output[(index + size - 7 % size) % size].toInt() and 0xFF
            val second = output[(index + size - 37 % size) % size].toInt() and 0xFF
            val third = output[(index + size - 177 % size) % size].toInt() and 0xFF
            output[index % size] = ((output[index % size].toInt() and 0xFF) xor
                rotl8(first, 1) xor rotl8(second, 6) xor rotl8(third, 5)).toByte()
        }
        for (index in output.indices) {
            output[index] = ((output[index].toInt() and 0xFF) - 0x92).toByte()
        }
        return output
    }

    fun mixProvisioningHardwareSeed(data: ByteArray, parameters: ByteArray): ByteArray {
        require(data.size in 80..256 && parameters.size == 128) {
            "expected 80..256 input bytes and 128 parameters"
        }
        fun db(i: Int) = data[i].toInt() and 0xFF
        val sizeInput = data.size
        var lengthSum = 11
        for (index in 0 until sizeInput + 172) {
            val decoded = (db(index % sizeInput) + 0x92) and 0xFF
            lengthSum = (lengthSum + 34 * (decoded % 41)) % 41
        }
        val output = ByteArray(20 + lengthSum) { 0x87.toByte() }
        val state = IntArray(STATE_SIZE) { (db(it % sizeInput) + 0x92) and 0xFF }
        mixState(state, false)
        val adjustedState = ProvisioningAdjust.adjustHardwareMixer(state, output, parameters)
        val size = output.size
        for (index in 0 until STATE_SIZE) {
            output[index % size] = ((output[index % size].toInt() and 0xFF) xor adjustedState[index]).toByte()
        }
        for (index in 0 until 256) {
            val first = output[((index - 7).toUInt() % size.toUInt()).toInt()].toInt() and 0xFF
            val second = output[((index - 37).toUInt() % size.toUInt()).toInt()].toInt() and 0xFF
            val third = output[((index - 177).toUInt() % size.toUInt()).toInt()].toInt() and 0xFF
            output[index % size] = ((output[index % size].toInt() and 0xFF) xor
                rotl8(first, 1) xor rotl8(second, 6) xor rotl8(third, 5)).toByte()
        }
        return output
    }

    fun makeProvisioningHardwareDigest(hardwareHash: ByteArray, parameters: ByteArray): ByteArray {
        require(parameters.size == 256) { "expected 256 parameters" }
        val seed = makeProvisioningHardwareSeed(hardwareHash, parameters.copyOfRange(0, 128))
        return Crypto.sha1(mixProvisioningHardwareSeed(seed, parameters.copyOfRange(128, 256)))
    }
}
