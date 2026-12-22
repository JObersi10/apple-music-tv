package com.applemusicktv.hiro

// Generated from hiro/auth/file_key.py mutate_file_key_state by docs/ode/gen_filekey.py - do not edit by hand.
internal object FileKeyGenerated {
    internal data class MutateResult(val state: IntArray, val tables: IntArray, val reduced: ByteArray)

    private fun cube(value: Int): Int { val v = value and 0xFF; return (v * v * v) and 0xFF }

    private fun xorShifts(value: Int, left: Int, right: Int): Int =
        ((value shl left) xor (value shr right)) and 0xFF

    private fun reductionInput(vararg bias: Int): ByteArray {
        fun b(i: Int) = bias[i] and 0xFF
        fun by(v: Int): Byte = (v and 0xFF).toByte()
        val outB = ByteArray(16)
        outB[0] = by(b(7) + b(6) + 0x97)
        outB[1] = 0x27
        outB[2] = by((rotl8B(b(12), 6) xor 0x61) + 0x87)
        outB[3] = by(b(5) + b(8) + 0xA9)
        outB[4] = 0xD5.toByte()
        outB[5] = 0x0F
        outB[6] = by((b(1) xor 0x70) + 0xB9)
        outB[7] = by((b(2) xor 0xDA) + 0x47)
        outB[8] = by(b(11) + 3)
        outB[9] = 0x25
        outB[10] = by(-b(3) + 0x0E)
        outB[11] = 0x23
        outB[12] = by(-b(0) + 0xEB)
        outB[13] = by(b(4) + (b(10) xor 0x34) + 0x0B)
        outB[14] = 0x93.toByte()
        outB[15] = by((b(9) xor 0x24) + 0xCD)
        return outB
    }
    private fun rotl8B(value: Int, shift: Int): Int { val v = value and 0xFF; return ((v shl (shift and 7)) or (v shr ((8 - shift) and 7))) and 0xFF }

    internal fun mutate(initialIn: ByteArray, tablesIn: ByteArray): MutateResult {
        val initial = IntArray(initialIn.size) { initialIn[it].toInt() and 0xFF }
        val st = initial.copyOf()
        val src = IntArray(tablesIn.size) { tablesIn[it].toInt() and 0xFF }
        val out = src.copyOf()
        var state_94_lookup: Int = out[(initial[40] and 63)]
        var state_94_mask: Int = out[(64 + (initial[52] and 63))]
        var selected_bits: Int = (((((state_94_lookup xor 115) and 117) or ((src[33] xor 115) and 138))) and 0xFF)
        st[94] = ((((initial[94] - (((selected_bits xor 115) and (((src[36] xor 115) and 32) or (state_94_mask and src[36]))) or ((((selected_bits xor 243) or ((src[36] xor 115) and 32)) or (state_94_mask and src[36])) and 43)))) and 0xFF)) and 0xFF
        st[64] = (((((initial[64] xor (AdiTables.FILE_KEY_FIXED_TABLE[(initial[85] and 63)] and 10)) xor 34)) and 0xFF)) and 0xFF
        var bias_2_lookup: Int = out[(initial[157] and 63)]
        var bias_6_lookup: Int = out[(initial[104] and 63)]
        out[8] = (252) and 0xFF
        st[175] = ((((initial[175] - initial[52])) and 0xFF)) and 0xFF
        var bias_1_lookup: Int = out[(64 + (initial[44] and 63))]
        st[100] = ((((initial[100] - 3)) and 0xFF)) and 0xFF
        out[67] = ((((out[(initial[17] and 63)] + src[67])) and 0xFF)) and 0xFF
        st[101] = ((((initial[101] - (((((((src[96] xor 115) and 140) or ((AdiTables.FILE_KEY_FIXED_TABLE[(initial[57] and 63)] xor 115) and 115)) xor 48)) and 0xFF) / 3))) and 0xFF)) and 0xFF
        var state_249_lookup: Int = AdiTables.FILE_KEY_FIXED_TABLE[(initial[217] and 63)]
        st[249] = ((((initial[249] - (((initial[7] shr 1) or ((state_249_lookup and 54) xor 6)) or (src[79] and ((state_249_lookup xor 115) or 54))))) and 0xFF)) and 0xFF
        st[30] = ((((initial[30] xor 88)) and 0xFF)) and 0xFF
        st[215] = (cube(((((out[(initial[241] and 63)] and 200) or (src[64] and 55))) and 0xFF))) and 0xFF
        var cubed_bits: Int = cube(((((initial[21] and initial[109]) or ((initial[21] or initial[109]) and 115))) and 0xFF))
        out[127] = (((out[((-cubed_bits) and 63)]) and 0xFF)) and 0xFF
        var table_62_lookup: Int = out[(initial[13] and 63)]
        out[62] = (((xorShifts((table_62_lookup and 44), (cube(initial[146]) and 7), ((-cube(initial[146])) and 7))) and 0xFF)) and 0xFF
        var table_11_shift: Int = out[(64 + (initial[220] and 63))]
        var majority_bits: Int = ((((src[74] and initial[131]) or (src[81] and (src[74] or initial[131])))) and 0xFF)
        out[11] = ((((src[11] + xorShifts(majority_bits, ((-table_11_shift) and 7), (table_11_shift and 7)))) and 0xFF)) and 0xFF
        var state_67_shift: Int = out[(64 + (initial[27] and 63))]
        st[67] = ((((initial[67] - xorShifts((initial[10] shr 1), ((-(state_67_shift * state_67_shift)) and 7), ((((state_67_shift * state_67_shift)) and 0xFF) and 7)))) and 0xFF)) and 0xFF
        st[195] = ((((initial[195] + ((AdiTables.FILE_KEY_FIXED_TABLE[(initial[136] and 63)] and 172) xor 22))) and 0xFF)) and 0xFF
        var bias_4_lookup: Int = out[(initial[182] and 63)]
        var table_104_left: Int = out[(initial[196] and 63)]
        var table_104_right: Int = out[(64 + (initial[21] and 63))]
        out[104] = (((((src[104] + out[(64 + (initial[127] and 63))]) - ((table_104_right and table_104_left) or (((table_104_right xor 50) or (table_104_left xor 50)) and 73)))) and 0xFF)) and 0xFF
        out[50] = ((((((((initial[140] + 64) and ((out[(64 + (initial[65] and 63))] and 2) xor 36)) xor 34) + 81) xor 115)) and 0xFF)) and 0xFF
        st[151] = (0) and 0xFF
        out[2] = ((((((((initial[134] and 137) or 116)) and 0xFF) / 5)) and 0xFF)) and 0xFF
        out[11] = ((((out[11] + ((((out[(initial[39] and 63)] xor 64) + 50) and 50) or (((((src[20] * 171) shr 9)) and 0xFF) and 77)))) and 0xFF)) and 0xFF
        st[237] = ((((initial[237] + (AdiTables.FILE_KEY_FIXED_TABLE[(initial[201] and 63)] xor 184))) and 0xFF)) and 0xFF
        var table_16_lookup: Int = out[((bias_4_lookup + 77) and 63)]
        var bias_0_lookup: Int = out[(64 + (initial[120] and 63))]
        out[16] = ((((src[16] + (((initial[208] + 43) and (out[8] xor 255)) or (out[8] and (table_16_lookup shr 1))))) and 0xFF)) and 0xFF
        var table_75_lookup: Int = out[(64 + (initial[162] and 63))]
        out[75] = ((((src[75] xor (((((table_75_lookup and 126) or ((src[4] xor 1) and ((table_75_lookup xor 115) or 126)))) and 0xFF) shr 1))) and 0xFF)) and 0xFF
        out[37] = ((((((out[(initial[65] and 63)] + 49) xor src[37]) xor 18)) and 0xFF)) and 0xFF
        out[117] = (((((-initial[103]) + src[117])) and 0xFF)) and 0xFF
        st[227] = ((((initial[227] + (254 * out[(64 + (initial[173] and 63))]))) and 0xFF)) and 0xFF
        var scaled_lookup: Int = ((((((AdiTables.FILE_KEY_FIXED_TABLE[(initial[56] and 63)] xor 161) * 171) and 65024) shr 9)) and 0xFF)
        out[64] = ((((out[(64 + (scaled_lookup and 63))] xor src[64])) and 0xFF)) and 0xFF
        out[31] = ((((src[31] + (-(initial[26] * initial[26])))) and 0xFF)) and 0xFF
        var table_39_lookup: Int = out[(initial[136] and 63)]
        var table_39_bits: Int = ((((table_39_lookup and src[66]) or (src[59] and (table_39_lookup or src[66])))) and 0xFF)
        out[39] = (((((((src[55] shr 1) and table_39_bits) or ((((((src[55] xor 115)) and 0xFF) shr 1) and 61) xor 57)) or (table_39_bits and 189))) and 0xFF)) and 0xFF
        var shifted_bits: Int = ((((initial[92] and (src[103] xor 255)) or (src[103] and 138))) and 0xFF)
        out[76] = ((((src[76] - xorShifts(shifted_bits, ((initial[155] / 5) and 7), ((-(initial[155] / 5)) and 7)))) and 0xFF)) and 0xFF
        out[26] = ((((src[26] xor 253)) and 0xFF)) and 0xFF
        out[24] = ((((src[24] + ((211 * src[47]) * src[47]))) and 0xFF)) and 0xFF
        var bias_11_lookup: Int = out[(initial[116] and 63)]
        st[96] = (((((254 * out[(64 + (initial[85] and 63))]) - 1)) and 0xFF)) and 0xFF
        var state_39_bits: Int = ((((initial[39] shr 1) and 51)) and 0xFF)
        out[54] = ((((src[54] xor (out[((state_39_bits + 38) and 63)] and (AdiTables.FILE_KEY_FIXED_TABLE[(initial[33] and 63)] xor 71)))) and 0xFF)) and 0xFF
        var table_52_left: Int = out[(64 + (initial[239] and 63))]
        var bias_9_lookup: Int = out[(64 + (initial[105] and 63))]
        var table_122_bits: Int = ((((src[20] and (src[35] xor 127)) or ((initial[221] + 128) and src[35]))) and 0xFF)
        out[122] = ((((((((initial[142] and 128) or (table_122_bits and 127)) - ((table_122_bits * 2) and 230)) + 115) xor 115)) and 0xFF)) and 0xFF
        st[44] = ((((initial[44] xor ((out[(initial[171] and 63)] / 5) + initial[24]))) and 0xFF)) and 0xFF
        out[104] = ((((((((initial[137] shr 1) and 95) or ((src[10] xor 115) and 32)) xor out[104]) xor 32)) and 0xFF)) and 0xFF
        out[25] = ((((src[25] xor (((((st[67] and 79) xor 32)) and 0xFF) * 3))) and 0xFF)) and 0xFF
        out[51] = (181) and 0xFF
        out[100] = ((((src[100] xor 189)) and 0xFF)) and 0xFF
        st[188] = ((((((((out[(initial[37] and 63)] xor 115) and 94) or ((src[81] xor 115) and 161)) xor 125) + initial[188])) and 0xFF)) and 0xFF
        var table_38_lookup: Int = AdiTables.FILE_KEY_FIXED_TABLE[(initial[193] and 63)]
        out[38] = ((((src[38] - (((table_38_lookup xor 71) and initial[61]) or (src[84] and ((table_38_lookup xor 71) or initial[61]))))) and 0xFF)) and 0xFF
        var table_52_right: Int = out[(initial[159] and 63)]
        out[52] = (((((((((((table_52_left or initial[148]) and 6) xor 6) and (table_52_right xor 113)) or ((table_52_left or initial[148]) and 2)) or ((table_52_right xor 115) and 17)) xor src[52]) xor 49)) and 0xFF)) and 0xFF
        var state_39_bias: Int = (((state_39_bits + 102)) and 0xFF)
        var table_28_bits: Int = ((((src[97] and initial[116]) or (src[30] and (src[97] or initial[116])))) and 0xFF)
        var shifted_bias: Int = (((state_39_bias shr 1)) and 0xFF)
        out[28] = (((((shifted_bias and table_28_bits) or (out[2] and (table_28_bits or shifted_bias)))) and 0xFF)) and 0xFF
        var table_35_lookup: Int = out[(64 + (initial[41] and 63))]
        var bias_12_lookup: Int = out[(64 + (st[188] and 63))]
        var table_35_bits: Int = ((((table_35_lookup and initial[247]) or (src[96] and (table_35_lookup or initial[247])))) and 0xFF)
        var shifted_table: Int = ((xorShifts(src[111], (initial[4] and 7), ((-initial[4]) and 7))) and 0xFF)
        out[35] = ((((src[35] + (((table_35_bits and shifted_table) or (out[62] and shifted_table)) or (table_35_bits and out[62])))) and 0xFF)) and 0xFF
        var square_input: Int = ((((src[53] and (src[123] xor 255)) or (src[123] and 35))) and 0xFF)
        out[20] = ((((square_input * square_input)) and 0xFF)) and 0xFF
        out[42] = (((((src[42] + src[3]) - ((src[125] and 37) xor 10))) and 0xFF)) and 0xFF
        var bias_bits: Int = ((((bias_0_lookup and src[81]) or (src[73] and (bias_0_lookup or src[81])))) and 0xFF)
        var shifted_constant: Int = xorShifts(55, (src[3] and 7), ((-src[3]) and 7))
        val reduced = reductionInput(((((bias_bits and src[117]) or (((bias_bits xor 48) or (src[117] xor 48)) and 79))) and 0xFF), (((bias_1_lookup / 5)) and 0xFF), (((((initial[125] and 201) or 2) xor ((bias_2_lookup xor 255) - 2))) and 0xFF), (((cubed_bits + 128)) and 0xFF), (((bias_4_lookup + 26)) and 0xFF), (((scaled_lookup + 111)) and 0xFF), ((((((src[68] and 159) xor 62) and (bias_6_lookup * bias_6_lookup)) xor 75)) and 0xFF), ((((shifted_constant and 45) or ((shifted_constant or 45) and src[82]))) and 0xFF), state_39_bias, (((((bias_9_lookup xor 115) and 32) or (((table_52_left or initial[148]) xor 20) and 198))) and 0xFF), (((AdiTables.FILE_KEY_FIXED_TABLE[(initial[239] and 63)] xor 115)) and 0xFF), (((((((initial[69] and 85) xor 34)) and 0xFF) * (bias_11_lookup xor 255))) and 0xFF), (((bias_12_lookup xor 115)) and 0xFF))
        return MutateResult(st, out, reduced)
    }
}
