package com.applemusicktv.hiro

/** ISO-BMFF box iteration, tenc parsing, CBCS sample decryption, protection stripping — port of hiro/media.py (acquire scope). */
object Mp4 {
    data class Box(val type: String, val start: Int, val size: Int, val headerSize: Int = 8) {
        val payloadStart: Int get() = start + headerSize
        val end: Int get() = start + size
    }

    private fun be32(data: ByteArray, off: Int): Int {
        var v = 0
        for (i in 0 until 4) v = (v shl 8) or (data[off + i].toInt() and 0xFF)
        return v
    }
    private fun be64(data: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (data[off + i].toLong() and 0xFF)
        return v
    }
    private fun typeAt(data: ByteArray, off: Int): String =
        String(data, off, 4, Charsets.ISO_8859_1)

    fun iterBoxes(data: ByteArray, start: Int = 0, end: Int = data.size): List<Box> {
        val out = mutableListOf<Box>()
        var offset = start
        while (offset + 8 <= end) {
            var size = be32(data, offset)
            val boxType = typeAt(data, offset + 4)
            var header = 8
            if (size == 1) {
                if (offset + 16 > end) break
                size = be64(data, offset + 8).toInt()
                header = 16
            } else if (size == 0) {
                size = end - offset
            }
            if (size < header || offset + size > end) {
                throw MediaError("malformed box", mapOf("box" to boxType, "offset" to offset, "size" to size))
            }
            out.add(Box(boxType, offset, size, header))
            offset += size
        }
        return out
    }

    fun findPath(data: ByteArray, path: List<String>): List<Pair<Int, Int>> {
        var current = listOf(0 to data.size)
        for (name in path) {
            val found = mutableListOf<Pair<Int, Int>>()
            for ((start, end) in current) {
                for (box in iterBoxes(data, start, end)) {
                    if (box.type == name) found.add(box.payloadStart to box.end)
                }
            }
            current = found
            if (current.isEmpty()) return emptyList()
        }
        return current
    }

    /** First stsd sample-entry type (e.g. "alac", "ec-3", "mp4a") in an init segment/file
     *  header, or null if the bytes don't carry a readable moov. Used to skip files this
     *  device cannot decode (e.g. ALAC on Fire TV) before handing them to ExoPlayer. */
    fun sampleEntryType(data: ByteArray): String? {
        val stbl = findPath(data, listOf("moov", "trak", "mdia", "minf", "stbl")).firstOrNull() ?: return null
        val stsd = iterBoxes(data, stbl.first, stbl.second).firstOrNull { it.type == "stsd" } ?: return null
        val entryAt = stsd.payloadStart + 8   // skip version/flags + entry_count
        if (entryAt + 8 > stsd.end || entryAt + 8 > data.size) return null
        return String(data, entryAt + 4, 4, Charsets.US_ASCII)
    }

    private fun boxesFillExactly(data: ByteArray, start: Int, end: Int): Boolean {
        if (start + 8 > end) return false
        var offset = start
        var count = 0
        while (offset + 8 <= end) {
            var size = be32(data, offset)
            var header = 8
            if (size == 1) {
                if (offset + 16 > end) return false
                size = be64(data, offset + 8).toInt()
                header = 16
            } else if (size == 0) {
                return false
            }
            if (size < header || offset + size > end) return false
            for (j in 0 until 4) {
                val b = data[offset + 4 + j].toInt() and 0xFF
                if (!(b in 0x20..0x7E)) return false
            }
            count++
            offset += size
        }
        return offset == end && count > 0
    }

    private fun sampleEntryChildStart(data: ByteArray, boxType: String, payload: Int, end: Int): Int {
        val candidates = if (boxType == "encv" || boxType == "avc1") intArrayOf(78, 8)
            else intArrayOf(28, 44, 64, 8)
        for (skip in candidates) {
            val pos = payload + skip
            if (pos + 8 > end) continue
            if (boxesFillExactly(data, pos, end)) return pos
        }
        for (pos in (payload + 8) until (end - 7)) {
            if (boxesFillExactly(data, pos, end)) return pos
        }
        return payload + if (boxType == "encv" || boxType == "avc1") 78 else 28
    }

    data class Tenc(
        val version: Int,
        val isProtected: Boolean,
        val ivSize: Int,
        val kid: ByteArray,
        val cryptByteBlock: Int,
        val skipByteBlock: Int,
        val constantIv: ByteArray,
    )

    private fun decodeTencPayload(payload: ByteArray): Tenc {
        if (payload.size < 24) throw MediaError("tenc box too short")
        val version = payload[0].toInt() and 0xFF
        val pattern = if (version > 0) payload[5].toInt() and 0xFF else 0
        val isProtected = payload[6].toInt() and 0xFF
        val ivSize = payload[7].toInt() and 0xFF
        val kid = payload.copyOfRange(8, 24)
        var constantIv = ByteArray(0)
        if (isProtected != 0 && ivSize == 0 && payload.size > 24) {
            val constLen = payload[24].toInt() and 0xFF
            if (payload.size < 25 + constLen) throw MediaError("tenc constant IV truncated")
            constantIv = payload.copyOfRange(25, 25 + constLen)
        }
        return Tenc(
            version = version, isProtected = isProtected != 0, ivSize = ivSize, kid = kid,
            cryptByteBlock = (pattern shr 4) and 0x0F, skipByteBlock = pattern and 0x0F,
            constantIv = constantIv)
    }

    fun parseTencEntries(data: ByteArray): Map<Int, Tenc> {
        val entries = findPath(data, listOf("moov", "trak", "mdia", "minf", "stbl", "stsd"))
        if (entries.isEmpty()) throw MediaError("no stsd found")
        val (start, end) = entries[0]
        val sampleEntries = iterBoxes(data, start + 8, end)
        val found = LinkedHashMap<Int, Tenc>()
        for ((index0, entry) in sampleEntries.withIndex()) {
            val index = index0 + 1
            val childStart = sampleEntryChildStart(data, entry.type, entry.payloadStart, entry.end)
            for (sinf in iterBoxes(data, childStart, entry.end)) {
                if (sinf.type != "sinf") continue
                for (child in iterBoxes(data, sinf.payloadStart, sinf.end)) {
                    if (child.type != "schi") continue
                    for (tenc in iterBoxes(data, child.payloadStart, child.end)) {
                        if (tenc.type != "tenc") continue
                        found[index] = decodeTencPayload(data.copyOfRange(tenc.payloadStart, tenc.end))
                    }
                }
            }
        }
        return found
    }

    fun parseTenc(data: ByteArray): Tenc {
        val found = parseTencEntries(data)
        if (found.isEmpty()) throw MediaError("no tenc box under stsd")
        return found.getValue(found.keys.min())
    }

    fun decryptSubsamples(
        sample: ByteArray,
        iv: ByteArray,
        key: ByteArray,
        subsamples: List<Pair<Int, Int>>,
        cryptBlocks: Int = 0,
        skipBlocks: Int = 0,
    ): ByteArray {
        if (iv.size !in listOf(8, 16)) {
            throw MediaError("sample IV must be 8 or 16 bytes", mapOf("length" to iv.size))
        }
        val fullIv = if (iv.size == 8) iv + ByteArray(8) else iv
        val subs = if (subsamples.isEmpty()) listOf(0 to sample.size) else subsamples
        if (cryptBlocks == 0 && skipBlocks == 0 && subs.size > 1) {
            val encrypted = java.io.ByteArrayOutputStream()
            val positions = mutableListOf<Pair<Int, Int>>()
            var cursor = 0
            for ((clearBytes, encryptedBytes) in subs) {
                cursor += clearBytes
                val start = cursor
                cursor += encryptedBytes
                if (cursor > sample.size) {
                    throw MediaError("subsample range exceeds sample",
                        mapOf("offset" to cursor, "length" to sample.size))
                }
                encrypted.write(sample, start, encryptedBytes)
                positions.add(start to encryptedBytes)
            }
            val encBytes = encrypted.toByteArray()
            val aligned = encBytes.size / 16 * 16
            if (aligned > 0) {
                val dec = Crypto.cbcDecrypt(key, fullIv, encBytes.copyOf(aligned))
                dec.copyInto(encBytes, 0)
            }
            val out = sample.copyOf()
            var offset = 0
            for ((start, size) in positions) {
                encBytes.copyInto(out, start, offset, offset + size)
                offset += size
            }
            return out
        }
        val out = java.io.ByteArrayOutputStream()
        var cursor = 0
        for ((clearBytes, encryptedBytes) in subs) {
            out.write(sample, cursor, clearBytes)
            cursor += clearBytes
            val region = sample.copyOfRange(cursor, cursor + encryptedBytes)
            cursor += encryptedBytes
            out.write(decryptRegion(region, fullIv, key, cryptBlocks, skipBlocks))
        }
        if (cursor < sample.size) out.write(sample, cursor, sample.size - cursor)
        return out.toByteArray()
    }

    private fun decryptRegion(region: ByteArray, iv: ByteArray, key: ByteArray, cryptBlocks: Int, skipBlocks: Int): ByteArray {
        if (cryptBlocks == 0 || skipBlocks == 0) {
            val aligned = region.size / 16 * 16
            if (aligned == 0) return region
            return Crypto.cbcDecrypt(key, iv, region.copyOf(aligned)) + region.copyOfRange(aligned, region.size)
        }
        val out = java.io.ByteArrayOutputStream()
        var index = 0
        var chainIv = iv
        val pattern = cryptBlocks * 16 + skipBlocks * 16
        while (index < region.size) {
            val cryptEnd = minOf(index + cryptBlocks * 16, region.size)
            val crypted = region.copyOfRange(index, cryptEnd)
            val aligned = crypted.size / 16 * 16
            if (aligned > 0) {
                out.write(Crypto.cbcDecrypt(key, chainIv, crypted.copyOf(aligned)))
                chainIv = crypted.copyOfRange(aligned - 16, aligned)
            }
            out.write(crypted, aligned, crypted.size - aligned)
            val skipEnd = minOf(index + pattern, region.size)
            out.write(region, cryptEnd, skipEnd - cryptEnd)
            index += pattern
        }
        return out.toByteArray()
    }

    private fun parseTfhd(moof: ByteArray, tfhd: Box): Pair<Int, Int> {
        val payloadOff = tfhd.payloadStart
        var flags = 0
        for (i in 0 until 3) flags = (flags shl 8) or (moof[payloadOff + 1 + i].toInt() and 0xFF)
        var pos = payloadOff + 8
        var sampleDescIndex = 1
        var defaultSampleSize = 0
        if (flags and 0x000001 != 0) pos += 8
        if (flags and 0x000002 != 0) { sampleDescIndex = be32(moof, pos); pos += 4 }
        if (flags and 0x000008 != 0) pos += 4
        if (flags and 0x000010 != 0) { defaultSampleSize = be32(moof, pos); pos += 4 }
        return sampleDescIndex to defaultSampleSize
    }

    private fun sencIvs(moof: ByteArray, senc: Box, ivSize: Int = 16): List<Pair<ByteArray, List<Pair<Int, Int>>>> {
        val payloadOff = senc.payloadStart
        if (senc.end - payloadOff < 8) return emptyList()
        var flags = 0
        for (i in 0 until 3) flags = (flags shl 8) or (moof[payloadOff + 1 + i].toInt() and 0xFF)
        val count = be32(moof, payloadOff + 4)
        var position = payloadOff + 8
        val entries = mutableListOf<Pair<ByteArray, List<Pair<Int, Int>>>>()
        for (n in 0 until count) {
            val iv = if (ivSize > 0) {
                moof.copyOfRange(position, position + ivSize).also { position += ivSize }
            } else ByteArray(0)
            var subsamples: List<Pair<Int, Int>> = emptyList()
            if (flags and 0x000002 != 0) {
                val subs = be32(moof, position).let { (it shr 16) and 0xFFFF }.let {
                    // subsample_count is u16 at position
                    ((moof[position].toInt() and 0xFF) shl 8) or (moof[position + 1].toInt() and 0xFF)
                }
                position += 2
                val pairs = mutableListOf<Pair<Int, Int>>()
                for (k in 0 until subs) {
                    val clear = ((moof[position].toInt() and 0xFF) shl 8) or (moof[position + 1].toInt() and 0xFF)
                    val encrypted = be32(moof, position + 2)
                    position += 6
                    pairs.add(clear to encrypted)
                }
                subsamples = pairs
            }
            entries.add(iv to subsamples)
        }
        return entries
    }

    fun decryptFragment(moof: ByteArray, mdat: ByteArray, key: ByteArray, tenc: Tenc, iv: ByteArray? = null): ByteArray =
        decryptFragment(moof, mdat, key, mapOf(1 to tenc), iv)

    fun decryptFragment(
        moof: ByteArray,
        mdat: ByteArray,
        key: ByteArray,
        tencMap: Map<Int, Tenc>,
        iv: ByteArray? = null,
    ): ByteArray {
        val traf = findPath(moof, listOf("moof", "traf"))
        if (traf.isEmpty()) throw MediaError("moof has no traf")
        val out = mdat.copyOf()
        for ((start, end) in traf) {
            val children = iterBoxes(moof, start, end)
            val truns = children.filter { it.type == "trun" }
            val sencs = children.filter { it.type == "senc" }
            val tfhds = children.filter { it.type == "tfhd" }
            if (truns.isEmpty()) continue
            val (sampleDescIndex, defaultSampleSize) = if (tfhds.isNotEmpty()) {
                parseTfhd(moof, tfhds[0])
            } else 1 to 0
            val activeTenc = tencMap[sampleDescIndex] ?: tencMap.getValue(tencMap.keys.min())
            val ivSize = activeTenc.ivSize
            val defaultIv = iv ?: if (activeTenc.constantIv.isEmpty()) ByteArray(ivSize.coerceAtLeast(16)) else activeTenc.constantIv
            var cursor: Int? = null
            val ivs = if (sencs.isNotEmpty()) sencIvs(moof, sencs[0], ivSize) else emptyList()
            var sampleIndex = 0
            for (trun in truns) {
                val payloadOff = trun.payloadStart
                var flags = 0
                for (i in 0 until 3) flags = (flags shl 8) or (moof[payloadOff + 1 + i].toInt() and 0xFF)
                val count = be32(moof, payloadOff + 4)
                var offset = 0
                var position = payloadOff + 8
                if (flags and 0x000001 != 0) {
                    offset = be32(moof, position)
                    position += 4
                }
                if (flags and 0x000004 != 0) position += 4
                if (flags and 0x000001 != 0 || cursor == null) {
                    cursor = offset - (moof.size + 8)
                    if (cursor < 0) throw MediaError("trun data offset points outside the mdat payload")
                }
                for (n in 0 until count) {
                    if (flags and 0x000100 != 0) position += 4
                    val size: Int
                    if (flags and 0x000200 != 0) {
                        size = be32(moof, position)
                        position += 4
                    } else if (defaultSampleSize > 0) {
                        size = defaultSampleSize
                    } else {
                        throw MediaError("trun without per-sample sizes is unsupported")
                    }
                    if (flags and 0x000400 != 0) position += 4
                    if (flags and 0x000800 != 0) position += 4
                    val sample = out.copyOfRange(cursor!!, cursor!! + size)
                    val sampleIv: ByteArray
                    val subsamples: List<Pair<Int, Int>>
                    if (sampleIndex < ivs.size) {
                        val (rawIv, subs) = ivs[sampleIndex]
                        sampleIv = if (rawIv.isEmpty()) defaultIv else rawIv
                        subsamples = subs
                    } else {
                        sampleIv = defaultIv
                        subsamples = emptyList()
                    }
                    val cur = cursor!!
                    val plain = decryptSubsamples(
                        sample, sampleIv, key, subsamples,
                        activeTenc.cryptByteBlock, activeTenc.skipByteBlock)
                    plain.copyInto(out, cur)
                    cursor = cur + size
                    sampleIndex++
                }
            }
        }
        return out
    }

    private val SAMPLE_ENTRY_ALIAS = mapOf(
        "enca" to "mp4a", "encv" to "avc1", "encs" to "mp4a", "drms" to "mp4a", "drmi" to "avc1")
    private val STRIP_DROP_BOXES = setOf("sinf", "pssh")
    private val STRIP_ENCRYPTION_GROUPS = setOf(
        byteArrayOf('s'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'g'.code.toByte()),
        byteArrayOf('s'.code.toByte(), 'e'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte()),
    )
    private val STRIP_RECURSIVE_CONTAINERS = setOf(
        "moov", "trak", "mdia", "minf", "stbl", "mvex", "edts", "dinf", "wave")

    private fun isEncryptionSampleGroup(data: ByteArray, box: Box): Boolean {
        if (box.type != "sbgp" && box.type != "sgpd") return false
        if (box.end - box.payloadStart < 8) return false
        val group = data.copyOfRange(box.payloadStart + 4, box.payloadStart + 8)
        return STRIP_ENCRYPTION_GROUPS.any { it.contentEquals(group) }
    }

    private fun packBox(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        val total = 8 + payload.size
        out[0] = (total shr 24).toByte(); out[1] = (total shr 16).toByte()
        out[2] = (total shr 8).toByte(); out[3] = total.toByte()
        type.toByteArray(Charsets.ISO_8859_1).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun frmaOf(data: ByteArray, start: Int, end: Int): String {
        for (box in iterBoxes(data, start, end)) {
            if (box.type != "sinf") continue
            for (child in iterBoxes(data, box.payloadStart, box.end)) {
                if (child.type != "frma") continue
                val payload = data.copyOfRange(child.payloadStart, child.end)
                if (payload.size >= 4) {
                    return String(payload, 0, 4, Charsets.ISO_8859_1).trim()
                }
            }
        }
        return ""
    }

    private fun stripBoxes(data: ByteArray, start: Int, end: Int): ByteArray {
        val parts = mutableListOf<ByteArray>()
        var offset = start
        while (offset + 8 <= end) {
            var size = be32(data, offset)
            var header = 8
            if (size == 1) {
                if (offset + 16 > end) {
                    parts.add(data.copyOfRange(offset, end))
                    break
                }
                size = be64(data, offset + 8).toInt()
                header = 16
            } else if (size == 0) {
                size = end - offset
            }
            if (size < header || offset + size > end) {
                parts.add(data.copyOfRange(offset, end))
                break
            }
            val boxEnd = offset + size
            val boxType = typeAt(data, offset + 4)
            val payload = offset + header
            val box = Box(boxType, offset, size, header)
            if (boxType in STRIP_DROP_BOXES || isEncryptionSampleGroup(data, box)) {
                offset = boxEnd
                continue
            }
            if (boxType in SAMPLE_ENTRY_ALIAS) {
                val childStart = sampleEntryChildStart(data, boxType, payload, boxEnd)
                val original = frmaOf(data, childStart, boxEnd)
                val name = (original.ifEmpty { SAMPLE_ENTRY_ALIAS.getValue(boxType) }).take(4)
                val fixedHeader = data.copyOfRange(payload, childStart)
                val children = stripBoxes(data, childStart, boxEnd)
                parts.add(packBox(name, fixedHeader + children))
            } else if (boxType == "stsd" && payload + 8 <= boxEnd) {
                val prefix = data.copyOfRange(payload, payload + 8)
                val children = stripBoxes(data, payload + 8, boxEnd)
                parts.add(packBox("stsd", prefix + children))
            } else if (boxType in STRIP_RECURSIVE_CONTAINERS) {
                val children = stripBoxes(data, payload, boxEnd)
                parts.add(packBox(boxType, children))
            } else {
                parts.add(data.copyOfRange(offset, boxEnd))
            }
            offset = boxEnd
        }
        return parts.fold(ByteArray(0)) { acc, b -> acc + b }
    }

    fun stripProtection(init: ByteArray): ByteArray = stripBoxes(init, 0, init.size)

    fun parseSegmentFragments(segment: ByteArray): List<Triple<ByteArray, Int, ByteArray>> {
        val boxes = iterBoxes(segment)
        val fragments = mutableListOf<Triple<ByteArray, Int, ByteArray>>()
        var pendingMoof: ByteArray? = null
        for (box in boxes) {
            if (box.type == "moof") {
                pendingMoof = segment.copyOfRange(box.start, box.end)
            } else if (box.type == "mdat" && pendingMoof != null) {
                val mdatOffset = box.payloadStart
                val mdatSize = box.end - box.payloadStart
                fragments.add(Triple(pendingMoof, mdatOffset, segment.copyOfRange(mdatOffset, mdatOffset + mdatSize)))
                pendingMoof = null
            }
        }
        if (fragments.isEmpty()) throw MediaError("segment needs both moof and mdat")
        return fragments
    }

    private val FRAGMENT_ENCRYPTION_BOXES = setOf("senc", "saiz", "saio", "sgpd", "sbgp")

    /**
     * Rebuild a decrypted moof without CENC auxiliary boxes (senc/saiz/saio/sgpd/sbgp and
     * encryption sample groups), fixing trun data_offsets by the size delta. Decrypted samples
     * with these boxes retained crash ExoPlayer's FragmentedMp4Extractor with an NPE in
     * parseTraf (observed on device, ERROR_CODE_IO_UNSPECIFIED) — the samples are clear, so the
     * encryption metadata must go too. The Python reference keeps them (ffprobe tolerates it);
     * this strip is the on-device divergence that makes the output playable by ExoPlayer.
     */
    fun stripFragmentProtection(moof: ByteArray): ByteArray {
        val moofBox = iterBoxes(moof).firstOrNull { it.type == "moof" } ?: return moof
        val rebuiltChildren = mutableListOf<ByteArray>()
        for (child in iterBoxes(moof, moofBox.payloadStart, moofBox.end)) {
            if (child.type != "traf") {
                rebuiltChildren.add(moof.copyOfRange(child.start, child.end))
                continue
            }
            val trafParts = mutableListOf<ByteArray>()
            for (b in iterBoxes(moof, child.payloadStart, child.end)) {
                if (b.type in FRAGMENT_ENCRYPTION_BOXES || isEncryptionSampleGroup(moof, b)) continue
                trafParts.add(moof.copyOfRange(b.start, b.end))
            }
            rebuiltChildren.add(packBox("traf", trafParts.fold(ByteArray(0)) { a, b -> a + b }))
        }
        val payload = rebuiltChildren.fold(ByteArray(0)) { a, b -> a + b }
        val rebuilt = packBox("moof", payload)
        val delta = moof.size - rebuilt.size
        if (delta == 0) return rebuilt
        // trun data_offset is relative to the moof start in these segments
        // (tfhd default-base-is-moof); shift it by the shrink delta.
        for (trafBox in iterBoxes(rebuilt, 8, rebuilt.size)) {
            if (trafBox.type != "traf") continue
            for (trun in iterBoxes(rebuilt, trafBox.payloadStart, trafBox.end)) {
                if (trun.type != "trun") continue
                val flags = be32(rebuilt, trun.payloadStart) and 0xFFFFFF
                if (flags and 0x000001 != 0) {
                    val pos = trun.payloadStart + 8
                    val nv = be32(rebuilt, pos) - delta
                    rebuilt[pos] = (nv shr 24).toByte()
                    rebuilt[pos + 1] = (nv shr 16).toByte()
                    rebuilt[pos + 2] = (nv shr 8).toByte()
                    rebuilt[pos + 3] = nv.toByte()
                }
            }
        }
        return rebuilt
    }

    fun decryptSegment(segment: ByteArray, key: ByteArray, tenc: Map<Int, Tenc>, iv: ByteArray? = null): ByteArray {
        val outParts = mutableListOf<ByteArray>()
        var pendingMoof: ByteArray? = null
        var fragments = 0
        for (box in iterBoxes(segment)) {
            when (box.type) {
                "moof" -> pendingMoof = segment.copyOfRange(box.start, box.end)
                "mdat" -> {
                    val moof = pendingMoof
                    if (moof != null) {
                        val mdat = segment.copyOfRange(box.payloadStart, box.end)
                        val plain = decryptFragment(moof, mdat, key, tenc, iv)
                        outParts.add(stripFragmentProtection(moof))
                        outParts.add(packBox("mdat", plain))
                        pendingMoof = null
                        fragments++
                    } else {
                        outParts.add(segment.copyOfRange(box.start, box.end))
                    }
                }
                else -> outParts.add(segment.copyOfRange(box.start, box.end))
            }
        }
        if (fragments == 0) throw MediaError("segment needs both moof and mdat")
        return outParts.fold(ByteArray(0)) { a, b -> a + b }
    }

    fun shiftSegmentBaseOffsets(segment: ByteArray, delta: Int): ByteArray {
        if (delta == 0 || segment.isEmpty()) return segment
        var data: ByteArray? = null
        for (moof in iterBoxes(segment)) {
            if (moof.type != "moof") continue
            for (traf in iterBoxes(segment, moof.payloadStart, moof.end)) {
                if (traf.type != "traf") continue
                for (tfhd in iterBoxes(segment, traf.payloadStart, traf.end)) {
                    if (tfhd.type != "tfhd" || tfhd.end - tfhd.payloadStart < 16) continue
                    var flags = 0
                    for (i in 0 until 3) flags = (flags shl 8) or (segment[tfhd.payloadStart + 1 + i].toInt() and 0xFF)
                    if (flags and 0x000001 != 0) {
                        val oldOff = be64(segment, tfhd.payloadStart + 8)
                        val newOff = oldOff + delta
                        if (newOff < 0) throw MediaError(
                            "shifted tfhd base_data_offset is negative",
                            mapOf("old_offset" to oldOff, "delta" to delta))
                        if (data == null) data = segment.copyOf()
                        for (j in 0 until 8) {
                            data[tfhd.payloadStart + 8 + j] = ((newOff shr (56 - 8 * j)) and 0xFF).toByte()
                        }
                    }
                }
            }
        }
        return data ?: segment
    }
}
