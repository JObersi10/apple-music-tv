import sys, pathlib
sys.path.insert(0, 'docs/ode/python-reference')
from hiro.auth.tables_gen import TABLES

def uarr(name, vals):
    body = ", ".join(f"0x{v & 0xFFFFFFFF:08x}u" for v in vals)
    return f"    internal val {name} = uintArrayOf({body})\n"

def barr(name, vals):
    body = ", ".join(f"0x{v & 0xFF:02x}.toByte()" for v in vals)
    return f"    internal val {name} = byteArrayOf({body})\n"

def iarr(name, vals):
    body = ", ".join(str(int(v)) for v in vals)
    return f"    internal val {name} = intArrayOf({body})\n"

out = ["package com.applemusicktv.hiro\n\n// Generated from hiro/auth/tables_gen.py TABLES by docs/ode/gen_adi_tables.py — do not edit by hand.\ninternal object AdiTables {\n"]
out.append(uarr("ANDROID_INITIAL", TABLES['adi/data/android_hash_data.hpp:initial_state']))
out.append(uarr("ANDROID_ROUND_CONSTANTS", TABLES['adi/data/android_hash_data.hpp:round_constants']))
out.append(uarr("ARITHMETIC_INITIAL", TABLES['adi/data/tables.hpp:arithmetic_hash_initial_state']))
out.append(uarr("ARITHMETIC_ROUND_CONSTANTS", TABLES['adi/data/tables.hpp:arithmetic_hash_round_constants']))
out.append(barr("ANDROID_SECONDARY", TABLES['adi/data/android_profile_data.hpp:secondary_cipher']))
out.append(iarr("ANDROID_MIXING_POSITIONS", TABLES['adi/data/android_profile_data.hpp:mixing_positions']))
out.append(barr("ANDROID_KEY_MAP", TABLES['adi/data/android_profile_data.hpp:key_map']))
out.append(iarr("ANDROID_KEY_SOURCES", TABLES['adi/data/android_profile_data.hpp:key_sources']))
out.append(barr("ANDROID_KEY_OFFSETS", TABLES['adi/data/android_profile_data.hpp:key_offsets']))
out.append(uarr("SAP_INITIAL_KEY_STREAM", TABLES['sap/data/keys.hpp:initial_key_stream_state']))
out.append(barr("SAP_KEY_MATERIAL_MASK", TABLES['sap/data/keys.hpp:key_material_mask']))
out.append(uarr("SAP_KEY_STREAM_COEFFICIENTS", TABLES['sap/data/keys.hpp:key_stream_coefficients']))
out.append(iarr("SAP_AES_SBOX", TABLES['sap/data/aes.hpp:aes_sbox']))
out.append(iarr("SAP_AES_INV_SBOX", TABLES['sap/data/aes.hpp:aes_inverse_sbox']))
out.append(barr("SAP_DECODER_CONSTANTS", TABLES['sap/data/session.hpp:decoder_constants']))
out.append(iarr("SAP_MAC_OFFSETS", TABLES['sap/mac_key.hpp:offsets']))
out.append(iarr("SAP_MAC_PAIRS", TABLES['sap/mac_key.hpp:pairs']))
out.append(iarr("SAP_MAC_ROWS", TABLES['sap/mac_key.hpp:rows']))
out.append(iarr("SAP_MAC_SOURCES", TABLES['sap/mac_key.hpp:sources']))
out.append(barr("SAP_MAC_RCON", TABLES['sap/mac_key.hpp:rcon']))
out.append(iarr("SAP_MAC_DIVISORS", TABLES['sap/mac_key.hpp:divisors']))
out.append(iarr("SAP_MAC_WIDTHS", TABLES['sap/mac_key.hpp:widths']))
out.append(iarr("SAP_PAIR_SOURCES", TABLES['sap/mac_key.hpp:sources#2']))
out.append(iarr("SAP_PAIR_OUTPUTS", TABLES['sap/mac_key.hpp:outputs']))
out.append(iarr("SAP_PAIR_PERMUTATION", TABLES['sap/mac_key.hpp:permutation']))
out.append(barr("MAC_SECONDARY", TABLES['adi/data/mac_profile_data.hpp:secondary_cipher']))
out.append(iarr("MAC_MIXING_POSITIONS", TABLES['adi/data/mac_profile_data.hpp:mixing_positions']))
out.append(barr("MAC_KEY_MAP", TABLES['adi/data/mac_profile_data.hpp:key_map']))
out.append(iarr("MAC_KEY_SOURCES", TABLES['adi/data/mac_profile_data.hpp:key_sources']))
out.append(barr("MAC_KEY_OFFSETS", TABLES['adi/data/mac_profile_data.hpp:key_offsets']))
out.append(uarr("MAC_HASH_INITIAL", TABLES['adi/data/mac_hash_data.hpp:initial_state']))
out.append(uarr("MAC_HASH_ROUND_CONSTANTS", TABLES['adi/data/mac_hash_data.hpp:round_constants']))
out.append(barr("ADI_STATE_DATA", TABLES['adi/parameters.cpp:state_data']))
out.append(barr("ADI_STORE_DATA", TABLES['adi/parameters.cpp:store_data']))
out.append(barr("ADI_REQUEST_DATA", TABLES['adi/parameters.cpp:request_data']))
out.append(barr("ADI_END_DATA", TABLES['adi/parameters.cpp:end_data']))
out.append(barr("SAP_PAYLOAD_PADDING", TABLES['sap/data/session.hpp:payload_padding']))
out.append(barr("SAP_PROFILE_PATTERN", TABLES['sap/session_blob.hpp:pattern']))
out.append(iarr("PROV_WORKING_BASE_SEED", TABLES['adi/provisioning/seed.cpp:working_base']))
out.append(iarr("PROV_WORKING_BASE_MIXER", TABLES['adi/provisioning/mixer.cpp:working_base']))
out.append(iarr("FILE_KEY_FIXED_TABLE", TABLES['adi/data/tables.hpp:file_key_fixed_table']))
out.append(iarr("FILE_KEY_INITIAL_TABLES", TABLES['adi/data/tables.hpp:file_key_initial_tables']))
out.append(barr("FILE_KEY_PREPARATION_BASE", TABLES['adi/data/tables.hpp:file_key_preparation_base']))
out.append(barr("FILE_KEY_INPUT_TO_HASH_MASK", TABLES['adi/data/tables.hpp:file_key_input_to_hash_mask']))
out.append(barr("FILE_KEY_REDUCTION_TO_HASH_MASK", TABLES['adi/data/tables.hpp:file_key_reduction_to_hash_mask']))
out.append(barr("ADI_ENCODED_KEY_OFFSETS", TABLES['adi/data/tables.hpp:encoded_key_offsets']))
out.append(barr("ADI_DECODED_KEY_OFFSETS", TABLES['adi/data/tables.hpp:decoded_key_offsets']))
out.append("}\n")

dest = pathlib.Path('android/app/src/main/java/com/applemusicktv/hiro/AdiTables.kt')
dest.write_text("".join(out))
print("wrote", dest, dest.stat().st_size)
