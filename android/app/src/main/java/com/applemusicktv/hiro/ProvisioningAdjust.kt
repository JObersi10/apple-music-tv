package com.applemusicktv.hiro

/**
 * Wrapper around the generated adjust cores: applies the adjustments list
 * and working/local xor tail exactly like provisioning_adjust.py.
 * State is IntArray(384) of unsigned bytes.
 */
object ProvisioningAdjust {

    fun adjustHardwareSeed(stateIn: IntArray, output: ByteArray, parameters: ByteArray): IntArray {
        val core = ProvisioningAdjustGenerated.adjustHardwareSeedCore(stateIn, parameters)
        applyTail(output, core)
        return core.state
    }

    fun adjustHardwareMixer(stateIn: IntArray, output: ByteArray, parameters: ByteArray): IntArray {
        val core = ProvisioningAdjustGenerated.adjustHardwareMixerCore(stateIn, parameters)
        applyTail(output, core)
        return core.state
    }

    private fun applyTail(output: ByteArray, core: ProvisioningAdjustGenerated.AdjustCoreResult) {
        for (index in core.adjustments.indices) {
            val slot = index % output.size
            output[slot] = ((output[slot].toInt() and 0xFF) + core.adjustments[index]).toByte()
        }
        for (index in 0 until 64) {
            val slot = index % output.size
            output[slot] = ((output[slot].toInt() and 0xFF) xor core.working[index] xor core.local[index]).toByte()
        }
    }
}
