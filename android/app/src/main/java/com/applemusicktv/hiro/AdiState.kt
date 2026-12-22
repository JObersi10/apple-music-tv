package com.applemusicktv.hiro

/** ADI state body + seed decryption — port of adi_state.py. */
object AdiState {

    const val PROFILE_STORE: ULong = 0xFFFFFFFFFFFFFFFFuL
    const val PROFILE_GRANDSLAM: ULong = 0xFFFFFFFFFFFFFFFEuL

    data class StateBody(
        val profile: ULong,
        val profileData: ByteArray,
        val secondary: ByteArray,
        val encryptedSeed: ByteArray,
        val extraData: ByteArray,
        val option: Int? = null,
    ) {
        fun validate() {
            if (profile == PROFILE_STORE) {
                require(secondary.size == 272) { "store profiles carry a 272-byte secondary block" }
            } else if (profile == PROFILE_GRANDSLAM) {
                require(secondary.size in intArrayOf(208, 384, 400)) {
                    "grandslam profiles carry 208, 384 or 400 bytes"
                }
            } else {
                throw IllegalArgumentException("unsupported ADI profile identifier")
            }
            require(profileData.size == 60) { "profile data must be 60 bytes" }
            require(encryptedSeed.size == 32) { "encrypted seed must be 32 bytes" }
            require(extraData.size == 8) { "extra data must be 8 bytes" }
        }

        fun seed(): ByteArray {
            val p = Parameters.state().seedCipher
            return decodeStateSeed(encryptedSeed, p.key, p.iv)
        }

        fun toDict(): Map<String, Any?> = mapOf(
            "profile" to profile.toString(),
            "profile_data" to Crypto.bytesToHex(profileData),
            "secondary" to Crypto.bytesToHex(secondary),
            "encrypted_seed" to Crypto.bytesToHex(encryptedSeed),
            "extra_data" to Crypto.bytesToHex(extraData),
            "option" to option,
        )

        companion object {
            fun fromDict(data: Map<String, Any?>): StateBody {
                fun hex(k: String) = Crypto.hexToBytes(data[k].toString())
                val body = StateBody(
                    profile = data["profile"].let {
                        if (it is Number) it.toLong().toULong() else it.toString().toULong()
                    },
                    profileData = hex("profile_data"),
                    secondary = hex("secondary"),
                    encryptedSeed = hex("encrypted_seed"),
                    extraData = hex("extra_data"),
                    option = (data["option"] as? Number)?.toInt(),
                )
                body.validate()
                return body
            }
        }
    }

    fun decodeStateSeed(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(ciphertext.size == 32) { "encrypted seed must be 32 bytes" }
        var previous = iv.copyOf()
        val out = ByteArray(32)
        for (offset in 0 until 32 step 16) {
            val block = ciphertext.copyOfRange(offset, offset + 16)
            val plaintext = AdiCore.aesBlockDecrypt(key, block)
            for (index in 0 until 16) {
                out[offset + index] = ((plaintext[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF)).toByte()
            }
            previous = block
        }
        return out
    }
}
