package com.applemusicktv.hiro

// Generated from hiro/auth/provisioning_adjust.py by docs/ode/gen_adjust.py - do not edit by hand.
internal object ProvisioningAdjustGenerated {
    internal data class AdjustCoreResult(
        val state: IntArray, val working: IntArray, val local: IntArray,
        val fixed: IntArray, val adjustments: IntArray,
    )

    private fun cube(value: Int): Int {
        val v = value and 0xFF
        return (v * v * v) and 0xFF
    }

    private fun xorShifts(value: Int, left: Int, right: Int): Int =
        ((value shl left) xor (value shr right)) and 0xFF

    private fun rotl8(value: Int, count: Int): Int {
        val v = value and 0xFF
        val c = count and 7
        return ((v shl c) or (v shr (8 - c))) and 0xFF
    }

    internal fun adjustHardwareSeedCore(initialIn: IntArray, parameters: ByteArray): AdjustCoreResult {
        val state = initialIn.copyOf()
        val initial = initialIn
        val working = AdiTables.PROV_WORKING_BASE_SEED.copyOf()
        val local = IntArray(64)
        val fixed = IntArray(64)
        for (index in 0 until 64) {
            local[index] = ((parameters[64 + index].toInt() and 0xFF) xor 0x78) and 0xFF
            fixed[index] = ((parameters[index].toInt() and 0xFF) + 0xE9) and 0xFF
        }
        var table_26_lookup: Int = fixed[(initial[90] and 63)]
        working[26] = ((((((((((((initial[75] * table_26_lookup) shr 1)) and 0xFF) - ((initial[75] * table_26_lookup) and 242)) + 121) xor 121)) and 0xFF)) and 0xFF)) and 0xFF
        state[197] = ((((((initial[69] + initial[197])) and 0xFF)) and 0xFF)) and 0xFF
        working[40] = ((((((initial[231] xor 243)) and 0xFF)) and 0xFF)) and 0xFF
        state[239] = ((((((initial[239] + 225)) and 0xFF)) and 0xFF)) and 0xFF
        var state_bits: Int = ((((initial[153] and 26) or (initial[194] and 228))) and 0xFF)
        local[23] = (((((((((state_bits shr 1) - (state_bits and 240)) + 120) xor 120)) and 0xFF)) and 0xFF)) and 0xFF
        local[6] = (((40) and 0xFF)) and 0xFF
        var table_5_lookup: Int = working[(initial[153] and 63)]
        working[5] = (((((((((119 + ((table_5_lookup and 24) xor 222)) - (((2 * 119) + (254 * ((table_5_lookup and 24) xor 34))) and 242)) + 121) xor 121)) and 0xFF)) and 0xFF)) and 0xFF
        local[5] = ((((((2 * (fixed[(initial[17] and 63)] / 5))) and 0xFF)) and 0xFF)) and 0xFF
        var shifted_constant: Int = ((xorShifts(119, (initial[230] and 7), ((0 - initial[230]) and 7))) and 0xFF)
        var output_mask: Int = (((shifted_constant and 146)) and 0xFF)
        working[11] = ((((((shifted_constant and 16)) and 0xFF)) and 0xFF)) and 0xFF
        var table_22_lookup: Int = local[(initial[51] and 63)]
        var table_22_shift: Int = working[(initial[112] and 63)]
        state[64] = ((((((working[(initial[103] and 63)] + initial[64])) and 0xFF)) and 0xFF)) and 0xFF
        state[11] = ((((((initial[121] shr 1)) and 0xFF)) and 0xFF)) and 0xFF
        working[32] = (((((((26 + 75) xor 128)) and 0xFF)) and 0xFF)) and 0xFF
        working[52] = ((((((220 xor (((((57 and 173) xor 131)) and 0xFF) / 5))) and 0xFF)) and 0xFF)) and 0xFF
        var table_45_lookup: Int = working[(initial[59] and 63)]
        var shifted_lookup: Int = ((xorShifts(((table_22_lookup and 144) xor 42), ((table_22_shift and 2) xor 7), ((table_22_shift and 2) xor 1))) and 0xFF)
        local[22] = ((((((shifted_lookup + 98)) and 0xFF)) and 0xFF)) and 0xFF
        working[45] = (((((((((253 + ((((((table_45_lookup xor 121)) and 0xFF) shr 1) and 28) xor 130)) - (((2 * 253) + ((table_45_lookup and 56) xor 60)) and 242)) + 121) xor 121)) and 0xFF)) and 0xFF)) and 0xFF
        working[53] = (((94) and 0xFF)) and 0xFF
        local[12] = (((132) and 0xFF)) and 0xFF
        var output_8_lookup: Int = local[(initial[75] and 63)]
        var table_2_left: Int = fixed[(initial[198] and 63)]
        var table_2_right: Int = fixed[(initial[163] and 63)]
        working[2] = ((((((124 + (((initial[65] and 51) or ((table_2_right and table_2_left) and 204)) or ((table_2_right or table_2_left) and 200)))) and 0xFF)) and 0xFF)) and 0xFF
        state[81] = (((((((2 * state[239]) + 164)) and 0xFF)) and 0xFF)) and 0xFF
        var difference_left: Int = local[(initial[130] and 63)]
        var difference_right: Int = working[(initial[83] and 63)]
        working[41] = ((((((161 xor ((((state[64] xor 255)) and 0xFF) * (initial[151] xor 45)))) and 0xFF)) and 0xFF)) and 0xFF
        var state_192_shift: Int = working[(initial[158] and 63)]
        state[192] = (((((((initial[192] xor (((80 shl ((state_192_shift and 7)))) and 0xFF)) xor (((80 shr (((0 - state_192_shift) and 7)))) and 0xFF))) and 0xFF)) and 0xFF)) and 0xFF
        var combined_left: Int = working[(initial[191] and 63)]
        var combined_right: Int = fixed[(initial[175] and 63)]
        state[76] = (((((((198 and 221) xor 134)) and 0xFF)) and 0xFF)) and 0xFF
        working[49] = ((((((128 + 67)) and 0xFF)) and 0xFF)) and 0xFF
        state[131] = ((((((initial[131] - ((fixed[(initial[160] and 63)] / 3) and 118))) and 0xFF)) and 0xFF)) and 0xFF
        var state_10_lookup: Int = local[(initial[210] and 63)]
        state[10] = ((((((initial[10] - (((state_10_lookup and 15) or (197 and ((state_10_lookup and 240) xor 15))).inv()))) and 0xFF)) and 0xFF)) and 0xFF
        working[22] = ((((((230 - (((working[(initial[72] and 63)] xor 221) and initial[139]) and 167))) and 0xFF)) and 0xFF)) and 0xFF
        var lookup_difference: Int = ((((difference_right - difference_left) or 8)) and 0xFF)
        var lookup_bias: Int = ((((0 - lookup_difference) - 13)) and 0xFF)
        local[14] = (((((((local[(initial[48] and 63)] - ((fixed[(lookup_bias and 63)] and (working[11] xor 255)) or (working[11] and 148))) + 218)) and 0xFF)) and 0xFF)) and 0xFF
        var combined_lookups: Int = ((((combined_left and combined_right) or ((combined_left or combined_right) and 125))) and 0xFF)
        var folded_bits: Int = rotl8(combined_lookups, 1)
        working[51] = ((((((folded_bits xor 193)) and 0xFF)) and 0xFF)) and 0xFF
        var output_9_shift: Int = local[(initial[146] and 63)]
        var square_lookup: Int = working[(initial[247] and 63)]
        working[32] = ((((((working[32] xor ((((225 and 226) xor 226) or (initial[203] and 225)) + 216))) and 0xFF)) and 0xFF)) and 0xFF
        var output_21_lookup: Int = local[(initial[211] and 63)]
        var state_77_left: Int = fixed[(initial[180] and 63)]
        var state_77_right: Int = fixed[(initial[194] and 63)]
        var state_77_bits: Int = (((((initial[23] xor 64) or state_77_left) and 185)) and 0xFF)
        state[77] = (((((((((initial[23] and state_77_left) or state_77_bits) and (state_77_right * 3)) or (((((3 * state_77_right) + 128) or (initial[23] and state_77_left)) or state_77_bits) and 117))) and 0xFF)) and 0xFF)) and 0xFF
        working[57] = (((((((lookup_difference + 109) + 77)) and 0xFF)) and 0xFF)) and 0xFF
        local[53] = (((initial[238]) and 0xFF)) and 0xFF
        local[41] = (((((cube(((fixed[(lookup_bias and 63)] + 128) and 99))) and 0xFF)) and 0xFF)) and 0xFF
        working[29] = ((((((156 - initial[207])) and 0xFF)) and 0xFF)) and 0xFF
        local[49] = ((((((((((initial[115] and 117) or (fixed[(initial[113] and 63)] and 138)) xor 27).inv()) xor 120)) and 0xFF)) and 0xFF)) and 0xFF
        var table_36_lookup: Int = working[(initial[185] and 63)]
        var table_36_mask: Int = local[(initial[242] and 63)]
        working[36] = (((((((fixed[(table_36_lookup and 63)] xor 196) xor ((table_36_mask and 67) or (57 and (table_36_mask or 67))))) and 0xFF)) and 0xFF)) and 0xFF
        local[46] = (((((((((28 and 193) xor 193) or (xorShifts(246, ((0 - initial[128]) and 7), (initial[128] and 7)) and 28)) xor 138)) and 0xFF)) and 0xFF)) and 0xFF
        local[48] = (((212) and 0xFF)) and 0xFF
        var table_10_lookup: Int = working[(initial[166] and 63)]
        working[10] = ((((((89 xor ((167 and (table_10_lookup xor 136)) or ((((167 xor 121).inv()) or ((table_10_lookup xor 121).inv())) and 81)))) and 0xFF)) and 0xFF)) and 0xFF
        var square_input: Int = ((((square_lookup and (local[6] xor 255)) or (local[6] and 105))) and 0xFF)
        var squared_lookup: Int = (((square_input * square_input)) and 0xFF)
        var table_34_lookup: Int = working[((squared_lookup and 63) xor 11)]
        var table_34_mask: Int = working[(initial[147] and 63)]
        working[34] = (((((((213 + table_34_lookup) + ((initial[53] and table_34_mask) or ((initial[53] or table_34_mask) and 51)))) and 0xFF)) and 0xFF)) and 0xFF
        var state_163_left: Int = local[(initial[116] and 63)]
        var state_163_right: Int = local[(initial[56] and 63)]
        var state_163_lookup: Int = working[(initial[143] and 63)]
        var square_adjustment: Int = (((squared_lookup xor 203)) and 0xFF)
        state[163] = ((((((initial[163] - (((state_163_lookup * 3) and (217 xor 255)) or (217 and ((state_163_right and (square_adjustment xor 255)) or (square_adjustment and state_163_left)))))) and 0xFF)) and 0xFF)) and 0xFF
        local[8] = (((((((140 and 203) xor 167)) and 0xFF)) and 0xFF)) and 0xFF
        var table_7_lookup: Int = fixed[(state[76] and 63)]
        working[7] = ((((((168 - ((table_7_lookup and 24) or (working[51] and (table_7_lookup or 24))))) and 0xFF)) and 0xFF)) and 0xFF
        working[2] = ((((((((((((((((lookup_bias or 195)) and 0xFF) * 205) and 64512) shr 10)) and 0xFF) xor 57) + 64) xor 121)) and 0xFF)) and 0xFF)) and 0xFF
        working[23] = ((((((21 + 5)) and 0xFF)) and 0xFF)) and 0xFF
        var output_0_lookup: Int = fixed[(initial[130] and 63)]
        var table_11_left: Int = local[(initial[32] and 63)]
        var table_11_right: Int = fixed[(state[10] and 63)]
        working[11] = ((((((initial[237] and ((table_11_left and table_11_right) or (((table_11_left xor 32) or table_11_right) and 222)))) and 0xFF)) and 0xFF)) and 0xFF
        state[32] = ((((((initial[32] - (((initial[111] / 5) and (folded_bits xor 62)) or (working[51] and 25)))) and 0xFF)) and 0xFF)) and 0xFF
        var output_delta: Int = ((((initial[180] and 195) or 16)) and 0xFF)
        val adjustments = intArrayOf(((((0 - (((((output_0_lookup and 136) or 23)) and 0xFF) * ((output_0_lookup and 136) or 23))) + 231)) and 0xFF), 120, 221, 111, 121, 178, ((((0 - lookup_difference) + 179)) and 0xFF), 136, ((((output_mask - ((((output_8_lookup + 207) and output_delta) or (((output_8_lookup xor 64) + 15) and 45)) or (output_delta and 45))) + 29)) and 0xFF), xorShifts(fixed[(initial[127] and 63)], ((output_9_shift + 182) and 7), (((output_9_shift xor 255) + 83) and 7)), 167, square_adjustment, 63, 65, 185, 6, 224, 187, working[51], 177, 99, ((((((output_21_lookup xor 24) or 158) + fixed[(initial[187] and 63)]) + 42)) and 0xFF), 195, 59, 125, (((shifted_lookup + 98)) and 0xFF), 195, 211, 165, 147, 148, 222)
        return AdjustCoreResult(state, working, local, fixed, adjustments)
    }

    internal fun adjustHardwareMixerCore(initialIn: IntArray, parameters: ByteArray): AdjustCoreResult {
        val state = initialIn.copyOf()
        val initial = initialIn
        val working = AdiTables.PROV_WORKING_BASE_MIXER.copyOf()
        val local = IntArray(64)
        val fixed = IntArray(64)
        for (index in 0 until 64) {
            local[index] = ((parameters[64 + index].toInt() and 0xFF) xor 0x7D) and 0xFF
            fixed[index] = ((parameters[index].toInt() and 0xFF) + 0xBA) and 0xFF
        }
        working[26] = ((((((initial[54] xor 115)) and 0xFF)) and 0xFF)) and 0xFF
        working[40] = (((250) and 0xFF)) and 0xFF
        local[25] = (((75) and 0xFF)) and 0xFF
        local[47] = (((((((((local[(initial[144] and 63)] and 238) xor 254) + 21) xor 202)) and 0xFF)) and 0xFF)) and 0xFF
        local[58] = (((((((0 - initial[97]) + 232)) and 0xFF)) and 0xFF)) and 0xFF
        state[227] = (((initial[63]) and 0xFF)) and 0xFF
        local[26] = ((((((((((0 - (((237 xor 255) and 201) or (237 and (initial[148] + 107)))) + 49) xor 125) + 128) xor 125)) and 0xFF)) and 0xFF)) and 0xFF
        state[34] = (((((((working[(initial[28] and 63)] + initial[34]) + 75)) and 0xFF)) and 0xFF)) and 0xFF
        local[8] = ((((((((fixed[(initial[41] and 63)] or 237).inv()) or (((142 * 253) + 186) and 236))) and 0xFF)) and 0xFF)) and 0xFF
        var rotation_source: Int = fixed[(initial[191] and 63)]
        var table_2_left: Int = working[(initial[103] and 63)]
        var table_2_right: Int = working[(initial[24] and 63)]
        working[2] = (((((((((initial[80] * table_2_left) and (table_2_right * 154)) or ((table_2_right * 154) and 118)) or ((initial[80] * table_2_left) and 118))) and 0xFF)) and 0xFF)) and 0xFF
        state[199] = ((((((initial[199] - ((initial[178] and 165) or ((initial[114] * 3) and 90)))) and 0xFF)) and 0xFF)) and 0xFF
        working[38] = ((((((65 + fixed[(initial[29] and 63)])) and 0xFF)) and 0xFF)) and 0xFF
        state[95] = ((((((initial[95] - local[(initial[5] and 63)])) and 0xFF)) and 0xFF)) and 0xFF
        working[15] = (((((((235 + (2 * working[(initial[52] and 63)])) - cube(initial[54]))) and 0xFF)) and 0xFF)) and 0xFF
        working[10] = (((((((initial[148] + 77) xor 128)) and 0xFF)) and 0xFF)) and 0xFF
        working[50] = (((66) and 0xFF)) and 0xFF
        var table_11_lookup: Int = working[(initial[184] and 63)]
        var table_11_shift: Int = working[(initial[65] and 63)]
        local[14] = (((((((((((local[58] and 109) xor 146)) and 0xFF) * ((local[58] and 109) xor 146)) + 38)) and 0xFF)) and 0xFF)) and 0xFF
        local[28] = ((((((((initial[158] and local[(initial[37] and 63)]) - initial[51]) xor 173)) and 0xFF)) and 0xFF)) and 0xFF
        local[11] = (((xorShifts((table_11_lookup and 129), ((table_11_shift and 4) xor 5), ((table_11_shift and 4) xor 3))) and 0xFF)) and 0xFF
        var output_2_shift: Int = working[(initial[109] and 63)]
        var majority_left: Int = fixed[(initial[245] and 63)]
        var majority_right: Int = fixed[(initial[45] and 63)]
        local[62] = (((((((((initial[69] + 128) and 16) or ((initial[112] * 2) and 108)) xor 107)) and 0xFF)) and 0xFF)) and 0xFF
        var state_24_mask: Int = local[(initial[24] and 63)]
        var lookup_bias: Int = (((((0 - (rotation_source shr 1)) + (rotation_source and 54)) + 100)) and 0xFF)
        var rotated_bits: Int = (((((initial[162] and rotl8(rotation_source, 7)) or ((initial[162] or lookup_bias) and 24)) xor 99)) and 0xFF)
        var state_24_lookup: Int = fixed[(rotated_bits and 63)]
        working[42] = (((150) and 0xFF)) and 0xFF
        state[24] = ((((((((state_24_lookup or 205) xor ((state_24_mask xor 125) and 71)) xor 229)) and 0xFF)) and 0xFF)) and 0xFF
        var state_95_bits: Int = (((((initial[95] and 22) xor 49) + 99)) and 0xFF)
        working[3] = (((((((state_95_bits and 138) xor 100)) and 0xFF)) and 0xFF)) and 0xFF
        var combined_left: Int = local[(initial[74] and 63)]
        var cubed_bits: Int = cube((((state_95_bits or (initial[200] + 128))) and 0xFF))
        var combined_right: Int = local[(((0 - cubed_bits) + 22) and 63)]
        local[40] = ((((((cube(((((initial[245] and 24) xor 99)) and 0xFF)) + 174)) and 0xFF)) and 0xFF)) and 0xFF
        state[174] = ((((((((0 - fixed[(working[(initial[92] and 63)] and 63)]) - fixed[(initial[6] and 63)]) + initial[174])) and 0xFF)) and 0xFF)) and 0xFF
        var state_103_lookup: Int = working[(initial[59] and 63)]
        var majority_bits: Int = ((((majority_right and majority_left) or ((majority_right or majority_left) and state_95_bits))) and 0xFF)
        var table_bits: Int = (((((majority_bits and 153) or (local[26] and ((majority_bits xor 25) or 153))) xor 190)) and 0xFF)
        var selected_bits: Int = ((((state_103_lookup and 44) or (table_bits and ((state_103_lookup and 211) xor 44)))) and 0xFF)
        var shift_source: Int = (((initial[21] or fixed[(state[34] and 63)])) and 0xFF)
        state[103] = ((((((initial[103] xor xorShifts(selected_bits, (shift_source and 7), ((0 - shift_source) and 7)))) and 0xFF)) and 0xFF)) and 0xFF
        working[60] = ((((((151 + 4)) and 0xFF)) and 0xFF)) and 0xFF
        var state_23_bits: Int = ((((initial[45] and 244) or ((fixed[(initial[173] and 63)] / 3) and 9))) and 0xFF)
        state[23] = ((((((state_23_bits xor 2)) and 0xFF)) and 0xFF)) and 0xFF
        var shifted_lookup: Int = ((xorShifts(fixed[(((253 xor 127) + 198) and 63)], ((0 - initial[120]) and 7), (initial[120] and 7))) and 0xFF)
        var scaled_bits: Int = (((((3 * rotated_bits) and 61) + rotated_bits)) and 0xFF)
        state[235] = ((((((initial[235] xor ((shifted_lookup and scaled_bits) or ((shifted_lookup or scaled_bits) and 222)))) and 0xFF)) and 0xFF)) and 0xFF
        working[15] = ((((((working[15] + 50)) and 0xFF)) and 0xFF)) and 0xFF
        working[53] = ((((((19 xor ((((225 and 188) xor 188) and (working[38] xor 255)) or (((0 - cubed_bits) + 150) and working[38])))) and 0xFF)) and 0xFF)) and 0xFF
        state[126] = ((((((initial[126] xor ((((local[(initial[74] and 63)] + 59)) and 0xFF) * 3))) and 0xFF)) and 0xFF)) and 0xFF
        state[224] = (((238) and 0xFF)) and 0xFF
        state[253] = (((initial[146]) and 0xFF)) and 0xFF
        var table_36_left: Int = local[(state[235] and 63)]
        var table_36_right: Int = working[(initial[111] and 63)]
        state[10] = ((((((initial[10] + 125)) and 0xFF)) and 0xFF)) and 0xFF
        working[36] = (((((((((initial[99] * 2) xor (((table_36_right xor 90) and 240) or ((table_36_left xor 125) and 15))) xor 225) xor 93)) and 0xFF)) and 0xFF)) and 0xFF
        var output_30_left: Int = working[(initial[9] and 63)]
        var output_30_right: Int = local[(initial[168] and 63)]
        var combined_lookups: Int = (((((combined_right xor 1) and (combined_left xor 1)) or (44 and ((combined_right xor 1) or (combined_left xor 1))))) and 0xFF)
        var lookup_index: Int = (((((combined_lookups shr 1) - (combined_lookups and 12)) + 6)) and 0xFF)
        working[13] = (((10) and 0xFF)) and 0xFF
        var table_2_mask: Int = local[(initial[53] and 63)]
        var table_2_bits: Int = (((fixed[(initial[105] and 63)] or 72)) and 0xFF)
        working[2] = (((((((table_2_bits and (table_2_mask xor 255)) or ((table_2_bits or (table_2_mask xor 255)) and 232))) and 0xFF)) and 0xFF)) and 0xFF
        var product: Int = (((local[(initial[22] and 63)] * fixed[(initial[165] and 63)])) and 0xFF)
        working[55] = ((((((product * product)) and 0xFF)) and 0xFF)) and 0xFF
        var output_7_lookup: Int = fixed[(working[(initial[62] and 63)] and 63)]
        state[252] = ((((((initial[252] xor 92)) and 0xFF)) and 0xFF)) and 0xFF
        working[51] = ((((((250 + (initial[210] or (local[58] + local[((output_7_lookup / 5) xor 52)])))) and 0xFF)) and 0xFF)) and 0xFF
        state[33] = ((((((initial[33] - ((((working[(initial[249] and 63)] * 161) shr 1)) and 0xFF))) and 0xFF)) and 0xFF)) and 0xFF
        local[27] = (((((((initial[217] * initial[217]) + 220)) and 0xFF)) and 0xFF)) and 0xFF
        state[172] = (((((((initial[172] xor (initial[40] and 81)) xor 213)) and 0xFF)) and 0xFF)) and 0xFF
        working[56] = (((((((initial[106] and (lookup_index xor 24)) or ((lookup_index xor 167) and ((initial[22] and 36) xor 139)))) and 0xFF)) and 0xFF)) and 0xFF
        var table_32_lookup: Int = fixed[(initial[181] and 63)]
        working[32] = ((((((232 + (((((local[(initial[130] and 63)] xor 125) and 50) or (fixed[(initial[213] and 63)] and 205)) xor 48) and ((table_32_lookup and local[8]) or (186 and (table_32_lookup or local[8])))))) and 0xFF)) and 0xFF)) and 0xFF
        var output_18_left: Int = working[(initial[165] and 63)]
        local[1] = ((((((local[(initial[35] and 63)] xor 60)) and 0xFF)) and 0xFF)) and 0xFF
        var output_18_right: Int = local[(initial[85] and 63)]
        val adjustments = intArrayOf((((lookup_index xor 231)) and 0xFF), 70, xorShifts((((fixed[(initial[254] and 63)] * 3)) and 0xFF), (output_2_shift and 7), ((0 - output_2_shift) and 7)), 250, 15, 44, 12, ((((output_7_lookup / 5) xor 116)) and 0xFF), 38, (((fixed[(initial[136] and 63)] + 37)) and 0xFF), 188, 107, 72, state_95_bits, 72, 161, 208, scaled_bits, ((((((output_18_right xor 125) and 94) or (((((output_18_left xor 90)) and 0xFF) * 2) and 160)) xor 252)) and 0xFF), 58, table_bits, 123, 107, ((((0 - cubed_bits) + 150)) and 0xFF), 238, 66, 119, initial[105], 250, 2, (((((output_30_left and output_30_right) or (((output_30_left xor 8) or (output_30_right xor 9)) and 118)) and 214)) and 0xFF), 103)
        return AdjustCoreResult(state, working, local, fixed, adjustments)
    }
}
