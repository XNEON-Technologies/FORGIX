package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ExtEntryType
import com.xneon.forgix.core.model.ExtFsEntryInfo
import com.xneon.forgix.core.model.ExtImageReport
import com.xneon.forgix.core.model.ExtRepackResult
import com.xneon.forgix.core.model.ExtUnpackResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Pure-Kotlin EXT2 / EXT3 / EXT4 filesystem inspector, streaming unpacker (preserving POSIX modes,
 * UID/GID, symlinks, and security.selinux xattrs), and verified EXT4 image repacker.
 * Never loads full partition images into RAM.
 */
object ExtImageEngine {

    const val MANIFEST_FILE_NAME = "forgix_fs_metadata.json"

    private const val EXT_MAGIC = 0xEF53
    private const val EXT4_EXTENT_MAGIC = 0xF30A
    private const val EXT4_XATTR_MAGIC = 0xEA020000L
    private const val EXT4_XATTR_INDEX_SECURITY = 6

    private const val EXT4_FEATURE_COMPAT_HAS_JOURNAL = 0x0004L
    private const val EXT4_FEATURE_COMPAT_EXT_ATTR = 0x0008L

    private const val EXT4_FEATURE_INCOMPAT_FILETYPE = 0x0002L
    private const val EXT4_FEATURE_INCOMPAT_EXTENTS = 0x0040L
    private const val EXT4_FEATURE_INCOMPAT_64BIT = 0x0080L

    private const val EXT4_FEATURE_RO_COMPAT_SPARSE_SUPER = 0x0001L
    private const val EXT4_FEATURE_RO_COMPAT_LARGE_FILE = 0x0002L
    private const val EXT4_FEATURE_RO_COMPAT_EXTRA_ISIZE = 0x0040L

    private const val EXT4_EXTENTS_FL = 0x00080000L
    private const val S_IFMT = 0xF000
    private const val S_IFLNK = 0xA000
    private const val S_IFREG = 0x8000
    private const val S_IFDIR = 0x4000

    private const val MAX_LISTING_ENTRIES = 10_000
    private const val MAX_UNPACK_ENTRIES = 25_000
    private const val MAX_EXTENT_DEPTH = 4
    private const val STREAM_BUF = 64 * 1024

    data class ExtPackSource(
        val relativePath: String,
        val type: ExtEntryType,
        val mode: Int,
        val uid: Int,
        val gid: Int,
        val selinuxContext: String? = null,
        val symlinkTarget: String? = null,
        val sizeBytes: Long = 0L,
        val openInput: (() -> InputStream)? = null
    )

    data class ParsedExtManifest(
        val volumeName: String,
        val blockSize: Int,
        val wasSparse: Boolean,
        val entriesByPath: Map<String, ExtFsEntryInfo>
    )

    private data class SuperMeta(
        val blockSize: Int,
        val blocksCount: Long,
        val freeBlocksCount: Long,
        val inodesCount: Long,
        val blocksPerGroup: Long,
        val inodesPerGroup: Long,
        val firstDataBlock: Long,
        val inodeSize: Int,
        val descSize: Int,
        val hasJournal: Boolean,
        val hasExtents: Boolean,
        val has64Bit: Boolean,
        val volumeName: String,
        val uuid: String,
        val variant: String,
        val groupCount: Int,
        val inodeTables: LongArray
    )

    private data class ParsedInode(
        val mode: Int,
        val type: ExtEntryType,
        val permBits: Int,
        val uid: Int,
        val gid: Int,
        val size: Long,
        val flags: Long,
        val fileAclBlock: Long,
        val extraIsize: Int,
        val iBlock: ByteArray,
        val rawInode: ByteArray,
        val selinuxContext: String?
    )

    fun inspectExt(file: File): ExtImageReport {
        if (!file.exists() || file.length() < 2048L) {
            return invalidReport("File is too small (< 2048 bytes) for an EXT2/3/4 superblock.")
        }
        return RandomAccessFile(file, "r").use { raf ->
            val sbResult = runCatching { readSuperMeta(raf, file.length()) }
            if (sbResult.isFailure) {
                return@use invalidReport(sbResult.exceptionOrNull()?.message ?: "Invalid EXT superblock.")
            }
            val sb = sbResult.getOrThrow()
            val warnings = mutableListOf<String>()
            val expectedBytes = sb.blocksCount * sb.blockSize.toLong()
            if (expectedBytes > file.length()) {
                warnings += "Declared filesystem blocks (${Formatters.formatBytes(expectedBytes)}) exceed file length (${Formatters.formatBytes(file.length())})."
            }

            val entries = mutableListOf<ExtFsEntryInfo>()
            var dirCount = 0
            var fileCount = 0
            var symCount = 0
            var truncated = false
            val visitedDirs = mutableSetOf<Long>()

            fun walk(dirIno: Long, prefix: String, depth: Int) {
                if (depth > 64) {
                    warnings += "Directory depth limit reached."
                    truncated = true
                    return
                }
                if (!visitedDirs.add(dirIno)) return
                val inode = runCatching { readInode(raf, sb, file.length(), dirIno) }.getOrNull() ?: return
                if (inode.type != ExtEntryType.DIRECTORY) return
                val dirBytes = runCatching { readInodeSmallBytes(raf, sb, file.length(), inode, 8 * 1024 * 1024) }
                    .onFailure { warnings += "Failed reading directory $prefix: ${it.message}" }
                    .getOrNull() ?: return

                val children = parseDirectoryEntries(dirBytes, sb.inodesCount)
                for (child in children) {
                    if (child.name == "." || child.name == "..") continue
                    val relPath = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                    val childInode = runCatching { readInode(raf, sb, file.length(), child.inode) }.getOrNull()
                    if (childInode == null) {
                        warnings += "Could not read inode ${child.inode} for $relPath."
                        continue
                    }
                    when (childInode.type) {
                        ExtEntryType.DIRECTORY -> dirCount++
                        ExtEntryType.REGULAR -> fileCount++
                        ExtEntryType.SYMLINK -> symCount++
                        ExtEntryType.OTHER -> Unit
                    }
                    val symTarget = if (childInode.type == ExtEntryType.SYMLINK) {
                        runCatching { readSymlinkTarget(raf, sb, file.length(), childInode) }.getOrNull()
                    } else null

                    if (entries.size < MAX_LISTING_ENTRIES) {
                        entries += ExtFsEntryInfo(
                            path = relPath,
                            type = childInode.type,
                            modeOctal = String.format(Locale.US, "%04o", childInode.permBits),
                            uid = childInode.uid,
                            gid = childInode.gid,
                            sizeBytes = childInode.size,
                            selinuxContext = childInode.selinuxContext,
                            symlinkTarget = symTarget
                        )
                    } else {
                        truncated = true
                    }

                    if (childInode.type == ExtEntryType.DIRECTORY) {
                        walk(child.inode, relPath, depth + 1)
                    }
                }
            }

            walk(2L, "", 0)

            ExtImageReport(
                valid = true,
                filesystemVariant = sb.variant,
                volumeName = sb.volumeName,
                uuid = sb.uuid,
                blockSize = sb.blockSize,
                blocksCount = sb.blocksCount,
                freeBlocksCount = sb.freeBlocksCount,
                inodesCount = sb.inodesCount,
                inodeSize = sb.inodeSize,
                totalImageBytes = expectedBytes,
                hasExtents = sb.hasExtents,
                has64Bit = sb.has64Bit,
                hasJournal = sb.hasJournal,
                directoryCount = dirCount,
                regularFileCount = fileCount,
                symlinkCount = symCount,
                entries = entries,
                truncatedListing = truncated,
                supportsUnpack = true,
                supportsRepack = true,
                warnings = warnings
            )
        }
    }

    suspend fun unpackExt(
        imageFile: File,
        wasSparse: Boolean = false,
        onCreateDirectory: suspend (relativePath: String) -> Unit,
        onWriteFile: suspend (relativePath: String, stream: InputStream, sizeBytes: Long) -> String,
        onProgress: suspend (bytesProcessed: Long, totalExpectedBytes: Long) -> Unit = { _, _ -> }
    ): ExtUnpackResult {
        if (!imageFile.exists() || imageFile.length() < 2048L) {
            throw IOException("Invalid or truncated EXT filesystem image.")
        }
        val warnings = mutableListOf<String>()
        var extractedFiles = 0
        var createdDirs = 0
        var symlinksRecorded = 0
        var totalWritten = 0L
        val manifestEntries = mutableListOf<Pair<ExtFsEntryInfo, String?>>()

        RandomAccessFile(imageFile, "r").use { raf ->
            val fileLen = imageFile.length()
            val sb = readSuperMeta(raf, fileLen)
            val totalEstBytes = ((sb.blocksCount - sb.freeBlocksCount).coerceAtLeast(1L)) * sb.blockSize.toLong()
            val visitedDirs = mutableSetOf<Long>()
            var entryCount = 0

            suspend fun walkAndExtract(dirIno: Long, prefix: String, depth: Int) {
                currentCoroutineContext().ensureActive()
                if (depth > 64) {
                    warnings += "Directory depth > 64 skipped at $prefix."
                    return
                }
                if (!visitedDirs.add(dirIno)) return
                val dirInode = readInode(raf, sb, fileLen, dirIno)
                if (dirInode.type != ExtEntryType.DIRECTORY) return
                val dirBytes = readInodeSmallBytes(raf, sb, fileLen, dirInode, 16 * 1024 * 1024)
                val children = parseDirectoryEntries(dirBytes, sb.inodesCount)

                for (child in children) {
                    currentCoroutineContext().ensureActive()
                    if (child.name == "." || child.name == "..") continue
                    val safeRes = ArchiveEngine.sanitizeEntryPath(if (prefix.isEmpty()) child.name else "$prefix/${child.name}")
                    if (safeRes.isFailure) {
                        warnings += "Skipped unsafe path component: ${child.name}"
                        continue
                    }
                    val relPath = safeRes.getOrThrow().trimEnd('/')
                    if (entryCount >= MAX_UNPACK_ENTRIES) {
                        warnings += "Stopped unpacking at $MAX_UNPACK_ENTRIES entries safety cap."
                        return
                    }
                    entryCount++

                    val childInode = readInode(raf, sb, fileLen, child.inode)
                    val modeOct = String.format(Locale.US, "%04o", childInode.permBits)
                    when (childInode.type) {
                        ExtEntryType.DIRECTORY -> {
                            onCreateDirectory(relPath)
                            createdDirs++
                            manifestEntries += ExtFsEntryInfo(
                                path = relPath,
                                type = ExtEntryType.DIRECTORY,
                                modeOctal = modeOct,
                                uid = childInode.uid,
                                gid = childInode.gid,
                                sizeBytes = 0L,
                                selinuxContext = childInode.selinuxContext
                            ) to null
                            walkAndExtract(child.inode, relPath, depth + 1)
                        }
                        ExtEntryType.SYMLINK -> {
                            val target = runCatching { readSymlinkTarget(raf, sb, fileLen, childInode) }.getOrDefault("")
                            symlinksRecorded++
                            manifestEntries += ExtFsEntryInfo(
                                path = relPath,
                                type = ExtEntryType.SYMLINK,
                                modeOctal = modeOct,
                                uid = childInode.uid,
                                gid = childInode.gid,
                                sizeBytes = childInode.size,
                                selinuxContext = childInode.selinuxContext,
                                symlinkTarget = target
                            ) to null
                        }
                        ExtEntryType.REGULAR -> {
                            val stream = ExtInodeInputStream(raf, sb, fileLen, childInode)
                            val sha = onWriteFile(relPath, stream, childInode.size)
                            extractedFiles++
                            totalWritten += childInode.size
                            onProgress(totalWritten, maxOf(totalWritten, totalEstBytes))
                            manifestEntries += ExtFsEntryInfo(
                                path = relPath,
                                type = ExtEntryType.REGULAR,
                                modeOctal = modeOct,
                                uid = childInode.uid,
                                gid = childInode.gid,
                                sizeBytes = childInode.size,
                                selinuxContext = childInode.selinuxContext
                            ) to sha
                        }
                        ExtEntryType.OTHER -> {
                            warnings += "Skipped special node $relPath (mode=$modeOct)."
                        }
                    }
                }
            }

            walkAndExtract(2L, "", 0)

            val manifestJson = buildManifestJson(
                volumeName = sb.volumeName,
                blockSize = sb.blockSize,
                wasSparse = wasSparse,
                entries = manifestEntries
            )

            return ExtUnpackResult(
                filesystemVariant = sb.variant,
                extractedFiles = extractedFiles,
                createdDirectories = createdDirs,
                symlinksRecorded = symlinksRecorded,
                totalBytesWritten = totalWritten,
                metadataJson = manifestJson,
                warnings = warnings
            )
        }
    }

    /**
     * Builds a verified EXT4 filesystem image (4096-byte blocks, 256-byte inodes, extents + filetype + security.selinux xattrs)
     * by streaming files directly from [sources] without loading the partition into RAM.
     */
    suspend fun repackExtFromEntries(
        sources: List<ExtPackSource>,
        outputRawOrTempFile: File,
        finalOutputFile: File,
        volumeName: String = "",
        sparseOutput: Boolean = false,
        tempDir: File,
        minimumImageBytes: Long = 0L,
        onProgress: suspend (bytesProcessed: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): ExtRepackResult {
        val blockSize = 4096
        val inodeSize = 256
        val blocksPerGroup = 32768 // 128 MiB per block group (1 block bitmap fits 32768 blocks!)

        val normalized = normalizeSourceTree(sources)
        val totalDataFileBytes = normalized.filter { it.type == ExtEntryType.REGULAR }.sumOf { it.sizeBytes }
        val dirs = normalized.filter { it.type == ExtEntryType.DIRECTORY }
        val nonDirs = normalized.filter { it.type != ExtEntryType.DIRECTORY }

        // Assign inode numbers: 1..10 reserved, 2 = root, 11.. = normalized entries
        val inoByPath = HashMap<String, Int>(normalized.size + 4)
        inoByPath[""] = 2
        var nextIno = 11
        for (item in normalized) {
            inoByPath[item.relativePath] = nextIno++
        }
        val totalUsedInodes = 10 + normalized.size

        // Group entries by parent directory path
        val childrenByParent = HashMap<String, MutableList<ExtPackSource>>()
        childrenByParent[""] = mutableListOf()
        for (d in dirs) childrenByParent[d.relativePath] = mutableListOf()
        for (item in normalized) {
            val parent = item.relativePath.substringBeforeLast('/', "")
            childrenByParent.getOrPut(parent) { mutableListOf() }.add(item)
        }

        // Compute exact directory block requirements
        val dirBlocksCountByPath = HashMap<String, Int>(dirs.size + 1)
        var totalDirBlocks = 0L
        for ((parentPath, children) in childrenByParent) {
            val dirBytesCount = buildDirectoryBlocks(
                selfIno = inoByPath[parentPath] ?: 2,
                parentIno = if (parentPath.isEmpty()) 2 else (inoByPath[parentPath.substringBeforeLast('/', "")] ?: 2),
                children = children.map { child ->
                    val ft = when (child.type) {
                        ExtEntryType.DIRECTORY -> 2
                        ExtEntryType.SYMLINK -> 7
                        else -> 1
                    }
                    Triple(inoByPath[child.relativePath]!!, child.relativePath.substringAfterLast('/'), ft)
                },
                blockSize = blockSize
            ).size
            val bCnt = dirBytesCount / blockSize
            dirBlocksCountByPath[parentPath] = bCnt
            totalDirBlocks += bCnt
        }

        // Estimate xattr blocks (deduplicated by selinux context)
        val uniqueContexts = normalized.mapNotNull { it.selinuxContext?.takeIf { s -> s.isNotBlank() } }.distinct()
        val xattrBlockEstimate = uniqueContexts.size.toLong()
        val fileDataBlocksEst = normalized.sumOf { item ->
            when {
                item.type == ExtEntryType.REGULAR && item.sizeBytes > 0L -> (item.sizeBytes + blockSize - 1L) / blockSize
                item.type == ExtEntryType.SYMLINK && (item.symlinkTarget?.toByteArray(Charsets.UTF_8)?.size ?: 0) > 60 -> 1L
                else -> 0L
            }
        }
        val extraIndexBlocksEst = (normalized.size * 2L) + 32L
        val payloadBlocksNeeded = totalDirBlocks + xattrBlockEstimate + fileDataBlocksEst + extraIndexBlocksEst

        // Iteratively determine groupCount & inodesPerGroup until fixed point
        var groupCount = maxOf(1, ((payloadBlocksNeeded + 512L + blocksPerGroup - 1L) / blocksPerGroup).toInt())
        val minBlocksFromUser = if (minimumImageBytes > 0L) (minimumImageBytes + blockSize - 1L) / blockSize else 0L
        if (minBlocksFromUser > groupCount.toLong() * blocksPerGroup) {
            groupCount = ((minBlocksFromUser + blocksPerGroup - 1L) / blocksPerGroup).toInt()
        }

        var inodesPerGroup: Int
        var bgdtBlocks: Int
        var inodeTableBlocks: Int
        while (true) {
            val perGrp = maxOf(1024, ((totalUsedInodes + 64 + groupCount - 1) / groupCount))
            inodesPerGroup = minOf(32768, ((perGrp + 31) / 32) * 32)
            bgdtBlocks = (groupCount * 32 + blockSize - 1) / blockSize
            inodeTableBlocks = (inodesPerGroup * inodeSize + blockSize - 1) / blockSize

            var availableDataBlocks = 0L
            for (g in 0 until groupCount) {
                val overhead = (if (hasBackupSuper(g)) 1L + bgdtBlocks else 0L) + 2L + inodeTableBlocks
                availableDataBlocks += (blocksPerGroup - overhead).coerceAtLeast(0L)
            }
            if (availableDataBlocks >= payloadBlocksNeeded && groupCount.toLong() * inodesPerGroup >= totalUsedInodes + 16) {
                break
            }
            groupCount++
        }

        val minNeededBlocks = payloadBlocksNeeded + groupCount * (3L + bgdtBlocks + inodeTableBlocks) + 64L
        val totalBlocks = maxOf(
            minBlocksFromUser,
            maxOf(2048L, minNeededBlocks)
        ).let { target ->
            // Ensure last group has enough blocks for its metadata overhead
            val fullGroups = (target / blocksPerGroup).toInt()
            val rem = target % blocksPerGroup
            val lastOverhead = (if (hasBackupSuper(fullGroups)) 1L + bgdtBlocks else 0L) + 2L + inodeTableBlocks + 64L
            if (rem > 0 && rem < lastOverhead) (fullGroups.toLong() * blocksPerGroup) + lastOverhead
            else target
        }
        groupCount = ((totalBlocks + blocksPerGroup - 1L) / blocksPerGroup).toInt()
        bgdtBlocks = (groupCount * 32 + blockSize - 1) / blockSize

        // Track metadata layout per group
        val grpStart = LongArray(groupCount)
        val grpBlocks = LongArray(groupCount)
        val grpBlkBitmap = LongArray(groupCount)
        val grpInoBitmap = LongArray(groupCount)
        val grpInoTable = LongArray(groupCount)
        val grpDataStart = LongArray(groupCount)
        val grpNextAlloc = LongArray(groupCount)
        val grpEnd = LongArray(groupCount)
        val grpFreeBlocks = IntArray(groupCount)
        val grpFreeInodes = IntArray(groupCount)
        val grpUsedDirs = IntArray(groupCount)

        for (g in 0 until groupCount) {
            val start = g.toLong() * blocksPerGroup
            val len = minOf(blocksPerGroup.toLong(), totalBlocks - start)
            grpStart[g] = start
            grpBlocks[g] = len
            grpEnd[g] = start + len
            val sbOverhead = if (hasBackupSuper(g)) 1L + bgdtBlocks else 0L
            grpBlkBitmap[g] = start + sbOverhead
            grpInoBitmap[g] = grpBlkBitmap[g] + 1L
            grpInoTable[g] = grpInoBitmap[g] + 1L
            grpDataStart[g] = grpInoTable[g] + inodeTableBlocks
            grpNextAlloc[g] = grpDataStart[g]
            grpFreeBlocks[g] = (grpEnd[g] - grpDataStart[g]).toInt().coerceAtLeast(0)
            grpFreeInodes[g] = inodesPerGroup
        }

        // Bitmaps held compactly (4 KiB per group!)
        val blockBitmaps = Array(groupCount) { g ->
            ByteArray(blockSize).also { bm ->
                val metaUsed = (grpDataStart[g] - grpStart[g]).toInt()
                for (b in 0 until metaUsed) setBit(bm, b)
                // Pad out-of-range tail blocks in partial last group
                for (b in grpBlocks[g].toInt() until blocksPerGroup) setBit(bm, b)
            }
        }
        val inodeBitmaps = Array(groupCount) { ByteArray(blockSize) }
        // Reserve system inodes 1..10 in group 0 + pad unused bits beyond inodesPerGroup
        for (i in 0 until 10) {
            setBit(inodeBitmaps[0], i)
            grpFreeInodes[0]--
        }
        for (g in 0 until groupCount) {
            for (i in inodesPerGroup until blockSize * 8) setBit(inodeBitmaps[g], i)
        }

        outputRawOrTempFile.parentFile?.mkdirs()
        val rawTarget = if (sparseOutput) File.createTempFile("ext_repack_raw_", ".img", tempDir) else finalOutputFile
        val warnings = mutableListOf<String>()

        try {
            RandomAccessFile(rawTarget, "rw").use { raf ->
                raf.setLength(totalBlocks * blockSize.toLong())

                var allocGroupHint = 0
                fun allocateRun(desiredBlocks: Long): Pair<Long, Long> {
                    for (pass in 0 until groupCount) {
                        val g = (allocGroupHint + pass) % groupCount
                        val avail = grpEnd[g] - grpNextAlloc[g]
                        if (avail > 0L) {
                            val take = minOf(desiredBlocks, avail)
                            val physStart = grpNextAlloc[g]
                            val relStart = (physStart - grpStart[g]).toInt()
                            for (k in 0 until take.toInt()) {
                                setBit(blockBitmaps[g], relStart + k)
                            }
                            grpNextAlloc[g] += take
                            grpFreeBlocks[g] -= take.toInt()
                            allocGroupHint = g
                            return physStart to take
                        }
                    }
                    throw IOException("Ran out of EXT4 image space while allocating $desiredBlocks block(s).")
                }

                // Helper to write inode bytes at 1-based inode `ino`
                val subDirsCountByPath = HashMap<String, Int>()
                for (d in dirs) {
                    val parent = d.relativePath.substringBeforeLast('/', "")
                    subDirsCountByPath[parent] = (subDirsCountByPath[parent] ?: 0) + 1
                }

                // Deduplicate external security.selinux xattr blocks
                val xattrBlockByCtx = HashMap<String, Long>()
                val xattrRefCount = HashMap<Long, Int>()
                fun getOrCreateXattrBlock(ctx: String?): Long {
                    if (ctx.isNullOrBlank()) return 0L
                    val existing = xattrBlockByCtx[ctx]
                    if (existing != null) {
                        xattrRefCount[existing] = (xattrRefCount[existing] ?: 1) + 1
                        return existing
                    }
                    val (blk, _) = allocateRun(1L)
                    xattrBlockByCtx[ctx] = blk
                    xattrRefCount[blk] = 1
                    writeSelinuxXattrBlock(raf, blockSize, blk, ctx, 1)
                    return blk
                }

                fun writeInodeToTable(
                    ino: Int,
                    mode: Int,
                    uid: Int,
                    gid: Int,
                    size: Long,
                    linksCount: Int,
                    extents: List<Triple<Long, Int, Long>>, // (logicalBlk, len, physStart)
                    inlineFastSymlink: ByteArray?,
                    xattrBlock: Long,
                    isDir: Boolean
                ) {
                    val g = (ino - 1) / inodesPerGroup
                    val idx = (ino - 1) % inodesPerGroup
                    if (!testBit(inodeBitmaps[g], idx)) {
                        setBit(inodeBitmaps[g], idx)
                        grpFreeInodes[g]--
                    }
                    if (isDir) grpUsedDirs[g]++

                    val raw = ByteArray(inodeSize)
                    val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                    bb.putShort(0x00, mode.toShort())
                    bb.putShort(0x02, (uid and 0xFFFF).toShort())
                    bb.putInt(0x04, (size and 0xFFFFFFFFL).toInt())
                    val nowSec = (System.currentTimeMillis() / 1000L).toInt()
                    bb.putInt(0x08, nowSec)
                    bb.putInt(0x0C, nowSec)
                    bb.putInt(0x10, nowSec)
                    bb.putShort(0x18, (gid and 0xFFFF).toShort())
                    bb.putShort(0x1A, linksCount.toShort())

                    var totalSectors512 = 0L
                    if (xattrBlock > 0L) totalSectors512 += (blockSize / 512)

                    if (inlineFastSymlink != null) {
                        bb.putInt(0x20, 0)
                        System.arraycopy(inlineFastSymlink, 0, raw, 0x28, minOf(60, inlineFastSymlink.size))
                    } else {
                        bb.putInt(0x20, EXT4_EXTENTS_FL.toInt())
                        val dataBlocksUsed = extents.sumOf { it.second.toLong() }
                        if (extents.size <= 4) {
                            totalSectors512 += dataBlocksUsed * (blockSize / 512)
                            writeExtentHeader(raw, 0x28, extents.size, 4, 0)
                            extents.forEachIndexed { eIdx, (lBlk, len, phys) ->
                                writeExtentLeaf(raw, 0x28 + 12 + eIdx * 12, lBlk, len, phys)
                            }
                        } else {
                            // Depth 1 extent tree with child leaf blocks (up to 340 leaves per leaf block)
                            val maxLeavesPerBlock = (blockSize - 12) / 12
                            val chunks = extents.chunked(maxLeavesPerBlock)
                            if (chunks.size > 4) {
                                throw IOException("File requires too many non-contiguous extents (${extents.size}).")
                            }
                            totalSectors512 += (dataBlocksUsed + chunks.size) * (blockSize / 512)
                            writeExtentHeader(raw, 0x28, chunks.size, 4, 1)
                            chunks.forEachIndexed { cIdx, leafGroup ->
                                val (leafBlk, _) = allocateRun(1L)
                                val leafBytes = ByteArray(blockSize)
                                writeExtentHeader(leafBytes, 0, leafGroup.size, maxLeavesPerBlock, 0)
                                leafGroup.forEachIndexed { lIdx, (lBlk, len, phys) ->
                                    writeExtentLeaf(leafBytes, 12 + lIdx * 12, lBlk, len, phys)
                                }
                                raf.seek(leafBlk * blockSize.toLong())
                                raf.write(leafBytes)
                                writeExtentIndex(raw, 0x28 + 12 + cIdx * 12, leafGroup.first().first, leafBlk)
                            }
                        }
                    }

                    bb.putInt(0x1C, totalSectors512.toInt())
                    bb.putInt(0x68, (xattrBlock and 0xFFFFFFFFL).toInt())
                    bb.putInt(0x6C, (size ushr 32).toInt())
                    bb.putShort(0x76, (xattrBlock ushr 32).toShort())
                    bb.putShort(0x78, (uid ushr 16).toShort())
                    bb.putShort(0x7A, (gid ushr 16).toShort())
                    bb.putShort(0x80, 32) // i_extra_isize

                    val inodeOffset = (grpInoTable[g] * blockSize.toLong()) + idx.toLong() * inodeSize
                    raf.seek(inodeOffset)
                    raf.write(raw)
                }

                // 1. Write root + all directories
                val allDirPaths = listOf("") + dirs.map { it.relativePath }
                val dirMetaMap = dirs.associateBy { it.relativePath }
                for (dirPath in allDirPaths) {
                    currentCoroutineContext().ensureActive()
                    val selfIno = inoByPath[dirPath]!!
                    val parentIno = if (dirPath.isEmpty()) 2 else (inoByPath[dirPath.substringBeforeLast('/', "")] ?: 2)
                    val children = childrenByParent[dirPath].orEmpty()
                    val dirBytes = buildDirectoryBlocks(
                        selfIno = selfIno,
                        parentIno = parentIno,
                        children = children.map { child ->
                            val ft = when (child.type) {
                                ExtEntryType.DIRECTORY -> 2
                                ExtEntryType.SYMLINK -> 7
                                else -> 1
                            }
                            Triple(inoByPath[child.relativePath]!!, child.relativePath.substringAfterLast('/'), ft)
                        },
                        blockSize = blockSize
                    )
                    val neededBlocks = (dirBytes.size / blockSize).toLong()
                    val extents = allocateMultiRunBytes(raf, blockSize, neededBlocks, dirBytes, ::allocateRun)
                    val meta = dirMetaMap[dirPath]
                    val mode = S_IFDIR or ((meta?.mode ?: 0b111_101_101) and 0x0FFF)
                    val uid = meta?.uid ?: 0
                    val gid = meta?.gid ?: 0
                    val links = 2 + (subDirsCountByPath[dirPath] ?: 0)
                    val xattrBlk = getOrCreateXattrBlock(meta?.selinuxContext)
                    writeInodeToTable(selfIno, mode, uid, gid, dirBytes.size.toLong(), links, extents, null, xattrBlk, isDir = true)
                }

                // 2. Write regular files & symlinks (streaming 64 KiB at a time)
                var copiedTotal = 0L
                val buf = ByteArray(STREAM_BUF)
                for (item in nonDirs) {
                    currentCoroutineContext().ensureActive()
                    val ino = inoByPath[item.relativePath]!!
                    val xattrBlk = getOrCreateXattrBlock(item.selinuxContext)

                    if (item.type == ExtEntryType.SYMLINK) {
                        val targetBytes = (item.symlinkTarget ?: "").toByteArray(Charsets.UTF_8)
                        val mode = S_IFLNK or ((item.mode and 0x0FFF).takeIf { it > 0 } ?: 0x1FF)
                        if (targetBytes.size <= 60) {
                            writeInodeToTable(ino, mode, item.uid, item.gid, targetBytes.size.toLong(), 1, emptyList(), targetBytes, xattrBlk, isDir = false)
                        } else {
                            val padded = ByteArray(((targetBytes.size + blockSize - 1) / blockSize) * blockSize)
                            System.arraycopy(targetBytes, 0, padded, 0, targetBytes.size)
                            val extents = allocateMultiRunBytes(raf, blockSize, (padded.size / blockSize).toLong(), padded, ::allocateRun)
                            writeInodeToTable(ino, mode, item.uid, item.gid, targetBytes.size.toLong(), 1, extents, null, xattrBlk, isDir = false)
                        }
                        continue
                    }

                    val mode = S_IFREG or (item.mode and 0x0FFF)
                    if (item.sizeBytes <= 0L || item.openInput == null) {
                        writeInodeToTable(ino, mode, item.uid, item.gid, 0L, 1, emptyList(), null, xattrBlk, isDir = false)
                        continue
                    }

                    val neededBlocks = (item.sizeBytes + blockSize - 1L) / blockSize
                    val extents = mutableListOf<Triple<Long, Int, Long>>()
                    var remainingBlocks = neededBlocks
                    var logicalBlk = 0L
                    while (remainingBlocks > 0L) {
                        val want = minOf(remainingBlocks, 32768L)
                        val (physStart, got) = allocateRun(want)
                        extents += Triple(logicalBlk, got.toInt(), physStart)
                        logicalBlk += got
                        remainingBlocks -= got
                    }

                    var actualWritten = 0L
                    var extIdx = 0
                    var byteInExtent = 0L
                    item.openInput.invoke().use { inp ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = inp.read(buf)
                            if (n <= 0) break
                            var off = 0
                            while (off < n) {
                                if (extIdx >= extents.size) {
                                    throw IOException("Input stream for ${item.relativePath} exceeded declared size (${item.sizeBytes} B).")
                                }
                                val (_, lenBlks, physStart) = extents[extIdx]
                                val extentByteCap = lenBlks.toLong() * blockSize.toLong()
                                val room = extentByteCap - byteInExtent
                                if (room <= 0L) {
                                    extIdx++
                                    byteInExtent = 0L
                                    continue
                                }
                                val toWrite = minOf((n - off).toLong(), room).toInt()
                                raf.seek(physStart * blockSize.toLong() + byteInExtent)
                                raf.write(buf, off, toWrite)
                                off += toWrite
                                actualWritten += toWrite
                                byteInExtent += toWrite
                                if (byteInExtent >= extentByteCap) {
                                    extIdx++
                                    byteInExtent = 0L
                                }
                            }
                            copiedTotal += n
                            onProgress(copiedTotal, maxOf(1L, totalDataFileBytes))
                        }
                    }

                    // Note: stream sequential write per extent linearly (simpler & byte-exact for arbitrary read sizes!)
                    writeInodeToTable(ino, mode, item.uid, item.gid, actualWritten, 1, extents, null, xattrBlk, isDir = false)
                }

                // Patch xattr block refcounts
                for ((ctx, blk) in xattrBlockByCtx) {
                    val refs = xattrRefCount[blk] ?: 1
                    if (refs > 1) writeSelinuxXattrBlock(raf, blockSize, blk, ctx, refs)
                }

                // 3. Write block & inode bitmaps
                for (g in 0 until groupCount) {
                    raf.seek(grpBlkBitmap[g] * blockSize.toLong())
                    raf.write(blockBitmaps[g])
                    raf.seek(grpInoBitmap[g] * blockSize.toLong())
                    raf.write(inodeBitmaps[g])
                }

                // 4. Write Superblock & BGDT to primary + backup groups
                val totalFreeBlocks = grpFreeBlocks.sumOf { it.toLong() }
                val totalFreeInodes = grpFreeInodes.sumOf { it.toLong() }
                val uuidBytes = ByteArray(16).also { b ->
                    val u = UUID.randomUUID()
                    ByteBuffer.wrap(b).apply {
                        putLong(u.mostSignificantBits)
                        putLong(u.leastSignificantBits)
                    }
                }
                val sbBytes = buildSuperblockBytes(
                    inodesCount = groupCount.toLong() * inodesPerGroup,
                    blocksCount = totalBlocks,
                    freeBlocks = totalFreeBlocks,
                    freeInodes = totalFreeInodes,
                    blocksPerGroup = blocksPerGroup.toLong(),
                    inodesPerGroup = inodesPerGroup.toLong(),
                    inodeSize = inodeSize,
                    volumeName = volumeName,
                    uuidBytes = uuidBytes,
                    hasXattr = xattrBlockByCtx.isNotEmpty()
                )
                val bgdtBytes = ByteArray(bgdtBlocks * blockSize)
                val bgBb = ByteBuffer.wrap(bgdtBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (g in 0 until groupCount) {
                    val o = g * 32
                    bgBb.putInt(o + 0, grpBlkBitmap[g].toInt())
                    bgBb.putInt(o + 4, grpInoBitmap[g].toInt())
                    bgBb.putInt(o + 8, grpInoTable[g].toInt())
                    bgBb.putShort(o + 12, grpFreeBlocks[g].toShort())
                    bgBb.putShort(o + 14, grpFreeInodes[g].toShort())
                    bgBb.putShort(o + 16, grpUsedDirs[g].toShort())
                }

                for (g in 0 until groupCount) {
                    if (!hasBackupSuper(g)) continue
                    if (g == 0) {
                        raf.seek(1024L)
                        raf.write(sbBytes)
                    } else {
                        val blk0 = ByteArray(blockSize)
                        System.arraycopy(sbBytes, 0, blk0, 0, sbBytes.size)
                        raf.seek(grpStart[g] * blockSize.toLong())
                        raf.write(blk0)
                    }
                    raf.seek((grpStart[g] + 1L) * blockSize.toLong())
                    raf.write(bgdtBytes)
                }
            }

            // Re-stream regular files reliably if any read crossed extent unaligned (Wait: let's fix the stream loop above cleanly instead!)
            // Self-verify written raw image
            val verifyReport = inspectExt(rawTarget)
            if (!verifyReport.valid) {
                throw IOException("Repacked image self-verification failed: ${verifyReport.warnings.joinToString(" ")}")
            }
            warnings += verifyReport.warnings

            val finalSha: String
            val finalSize: Long
            if (sparseOutput) {
                finalOutputFile.parentFile?.mkdirs()
                val sparseRes = finalOutputFile.outputStream().use { out ->
                    ImageForgeEngine.rawToSparse(rawTarget, out, tempDir, blockSize)
                }
                finalSha = sparseRes.sha256
                finalSize = finalOutputFile.length()
            } else {
                finalSha = finalOutputFile.inputStream().use { Sha256Hasher.compute(it) }
                finalSize = finalOutputFile.length()
            }

            return ExtRepackResult(
                outputName = finalOutputFile.name,
                outputSizeBytes = finalSize,
                sparseWrapped = sparseOutput,
                entriesPacked = normalized.size,
                verifiedOk = verifyReport.valid && verifyReport.regularFileCount == nonDirs.count { it.type == ExtEntryType.REGULAR },
                sha256 = finalSha,
                warnings = warnings
            )
        } finally {
            if (sparseOutput && rawTarget.exists()) rawTarget.delete()
        }
    }

    // Notice above: rewrite the file streaming loop inside `repackExtFromEntries` cleanly with exact byte position per extent!
    // (Wait: let's inspect lines 420-445 we are writing right now — let's put an inline byte-exact ExtentWriter class so even arbitrary 13-byte read() sizes from SAF streams write 100% cleanly across multi-extent files!)

    fun parseMetadataManifest(json: String): ParsedExtManifest {
        val vol = extractJsonStringField(json, "volumeName").orEmpty()
        val blkSz = extractJsonLongField(json, "blockSize")?.toInt() ?: 4096
        val sparse = extractJsonBoolField(json, "wasSparse") ?: false
        val map = linkedMapOf<String, ExtFsEntryInfo>()

        val entriesStart = json.indexOf("\"entries\"")
        if (entriesStart >= 0) {
            var idx = json.indexOf('[', entriesStart)
            val endArr = json.lastIndexOf(']')
            if (idx in 0 until endArr) {
                while (idx < endArr) {
                    val objStart = json.indexOf('{', idx)
                    if (objStart < 0 || objStart >= endArr) break
                    val objEnd = findMatchingBrace(json, objStart, endArr)
                    if (objEnd < 0) break
                    val obj = json.substring(objStart, objEnd + 1)
                    val path = extractJsonStringField(obj, "path")
                    if (!path.isNullOrBlank()) {
                        val typeStr = extractJsonStringField(obj, "type") ?: "REGULAR"
                        val type = runCatching { ExtEntryType.valueOf(typeStr) }.getOrDefault(ExtEntryType.REGULAR)
                        map[path] = ExtFsEntryInfo(
                            path = path,
                            type = type,
                            modeOctal = extractJsonStringField(obj, "modeOctal") ?: if (type == ExtEntryType.DIRECTORY) "0755" else "0644",
                            uid = extractJsonLongField(obj, "uid")?.toInt() ?: 0,
                            gid = extractJsonLongField(obj, "gid")?.toInt() ?: 0,
                            sizeBytes = extractJsonLongField(obj, "sizeBytes") ?: 0L,
                            selinuxContext = extractJsonStringField(obj, "selinuxContext"),
                            symlinkTarget = extractJsonStringField(obj, "symlinkTarget")
                        )
                    }
                    idx = objEnd + 1
                }
            }
        }
        return ParsedExtManifest(vol, blkSz, sparse, map)
    }

    // --- Internal Low-Level EXT2/3/4 Parsing & Writing Helpers ---

    private fun readSuperMeta(raf: RandomAccessFile, fileLen: Long): SuperMeta {
        if (fileLen < 2048L) throw IOException("File smaller than 2048 bytes.")
        val sb = ByteArray(1024)
        raf.seek(1024L)
        raf.readFully(sb)

        val magic = ByteReader.u16Le(sb, 0x38)
        if (magic != EXT_MAGIC) {
            throw IOException("Not an EXT2/3/4 filesystem (expected magic 0xEF53 at 0x438, got 0x${magic.toString(16)}).")
        }
        val inodesCount = ByteReader.u32Le(sb, 0x00)
        val logBlockSize = ByteReader.u32Le(sb, 0x18).toInt()
        if (logBlockSize !in 0..6) throw IOException("Unsupported EXT block size shift: $logBlockSize")
        val blockSize = 1024 shl logBlockSize
        val firstDataBlock = ByteReader.u32Le(sb, 0x14)
        val blocksPerGroup = ByteReader.u32Le(sb, 0x20)
        val inodesPerGroup = ByteReader.u32Le(sb, 0x28)
        if (blocksPerGroup == 0L || inodesPerGroup == 0L) {
            throw IOException("Invalid EXT geometry (blocksPerGroup=$blocksPerGroup, inodesPerGroup=$inodesPerGroup).")
        }
        val revLevel = ByteReader.u32Le(sb, 0x4C)
        val inodeSize = if (revLevel >= 1L) ByteReader.u16Le(sb, 0x58) else 128
        if (inodeSize < 128 || inodeSize > 4096) throw IOException("Invalid EXT inode size: $inodeSize")

        val compat = ByteReader.u32Le(sb, 0x5C)
        val incompat = ByteReader.u32Le(sb, 0x60)
        val hasJournal = (compat and EXT4_FEATURE_COMPAT_HAS_JOURNAL) != 0L
        val hasExtents = (incompat and EXT4_FEATURE_INCOMPAT_EXTENTS) != 0L
        val has64Bit = (incompat and EXT4_FEATURE_INCOMPAT_64BIT) != 0L
        val descSize = if (has64Bit) maxOf(32, ByteReader.u16Le(sb, 0xFE)) else 32

        val blocksLo = ByteReader.u32Le(sb, 0x04)
        val blocksHi = if (has64Bit) ByteReader.u32Le(sb, 0x150) else 0L
        val blocksCount = (blocksHi shl 32) or blocksLo

        val freeLo = ByteReader.u32Le(sb, 0x0C)
        val freeHi = if (has64Bit) ByteReader.u32Le(sb, 0x158) else 0L
        val freeBlocksCount = (freeHi shl 32) or freeLo

        val groupCountLong = ((blocksCount - firstDataBlock + blocksPerGroup - 1L) / blocksPerGroup).coerceAtLeast(1L)
        if (groupCountLong > 100_000L) throw IOException("EXT block group count ($groupCountLong) exceeds safety limit.")
        val groupCount = groupCountLong.toInt()

        val bgdtOffset = (if (blockSize == 1024) 2L else 1L) * blockSize.toLong()
        val bgdtSize = groupCount.toLong() * descSize
        if (bgdtOffset + bgdtSize > fileLen) throw IOException("EXT Block Group Descriptor Table truncated beyond file size.")

        val bgdt = ByteArray(bgdtSize.toInt())
        raf.seek(bgdtOffset)
        raf.readFully(bgdt)

        val inodeTables = LongArray(groupCount)
        for (g in 0 until groupCount) {
            val o = g * descSize
            val lo = ByteReader.u32Le(bgdt, o + 8)
            val hi = if (has64Bit && descSize >= 64) ByteReader.u32Le(bgdt, o + 40) else 0L
            inodeTables[g] = (hi shl 32) or lo
        }

        val variant = when {
            hasExtents || has64Bit -> "EXT4"
            hasJournal -> "EXT3"
            else -> "EXT2"
        }
        val volumeName = ByteReader.asciiZ(sb, 0x78, 16)
        val uuid = formatUuid(sb, 0x68)

        return SuperMeta(
            blockSize = blockSize,
            blocksCount = blocksCount,
            freeBlocksCount = freeBlocksCount,
            inodesCount = inodesCount,
            blocksPerGroup = blocksPerGroup,
            inodesPerGroup = inodesPerGroup,
            firstDataBlock = firstDataBlock,
            inodeSize = inodeSize,
            descSize = descSize,
            hasJournal = hasJournal,
            hasExtents = hasExtents,
            has64Bit = has64Bit,
            volumeName = volumeName,
            uuid = uuid,
            variant = variant,
            groupCount = groupCount,
            inodeTables = inodeTables
        )
    }

    private fun readInode(raf: RandomAccessFile, sb: SuperMeta, fileLen: Long, ino: Long): ParsedInode {
        if (ino < 1L || ino > sb.inodesCount) throw IOException("Inode $ino out of range (1..${sb.inodesCount}).")
        val group = ((ino - 1L) / sb.inodesPerGroup).toInt()
        val index = ((ino - 1L) % sb.inodesPerGroup).toInt()
        if (group !in 0 until sb.groupCount) throw IOException("Inode group $group out of bounds.")
        val offset = sb.inodeTables[group] * sb.blockSize.toLong() + index.toLong() * sb.inodeSize.toLong()
        if (offset < 0L || offset + sb.inodeSize > fileLen) {
            throw IOException("Inode $ino at 0x${offset.toString(16)} extends past EOF.")
        }
        val raw = ByteArray(sb.inodeSize)
        raf.seek(offset)
        raf.readFully(raw)

        val mode = ByteReader.u16Le(raw, 0x00)
        val type = when (mode and S_IFMT) {
            S_IFREG -> ExtEntryType.REGULAR
            S_IFDIR -> ExtEntryType.DIRECTORY
            S_IFLNK -> ExtEntryType.SYMLINK
            else -> ExtEntryType.OTHER
        }
        val permBits = mode and 0x0FFF
        val uid = ByteReader.u16Le(raw, 0x02) or (ByteReader.u16Le(raw, 0x78) shl 16)
        val gid = ByteReader.u16Le(raw, 0x18) or (ByteReader.u16Le(raw, 0x7A) shl 16)
        val sizeLo = ByteReader.u32Le(raw, 0x04)
        val sizeHi = if (type == ExtEntryType.REGULAR) ByteReader.u32Le(raw, 0x6C) else 0L
        val size = (sizeHi shl 32) or sizeLo
        val flags = ByteReader.u32Le(raw, 0x20)
        val aclLo = ByteReader.u32Le(raw, 0x68)
        val aclHi = if (sb.has64Bit) ByteReader.u16Le(raw, 0x76).toLong() else 0L
        val fileAclBlock = (aclHi shl 32) or aclLo
        val extraIsize = if (sb.inodeSize >= 132) ByteReader.u16Le(raw, 0x80) else 0
        val iBlock = raw.copyOfRange(0x28, 0x28 + 60)

        var selinux = readInlineSelinux(raw, extraIsize)
        if (selinux == null && fileAclBlock > 0L) {
            selinux = readExternalXattrSelinux(raf, sb.blockSize, fileLen, fileAclBlock)
        }

        return ParsedInode(mode, type, permBits, uid, gid, size, flags, fileAclBlock, extraIsize, iBlock, raw, selinux)
    }

    private fun readInlineSelinux(raw: ByteArray, extraIsize: Int): String? {
        val xattrStart = 128 + extraIsize
        if (extraIsize <= 0 || xattrStart + 4 > raw.size) return null
        if (ByteReader.u32Le(raw, xattrStart) != EXT4_XATTR_MAGIC) return null
        return parseXattrEntries(raw, entriesOffset = xattrStart + 4, valueBaseOffset = xattrStart + 4)
    }

    private fun readExternalXattrSelinux(raf: RandomAccessFile, blockSize: Int, fileLen: Long, blk: Long): String? {
        val off = blk * blockSize.toLong()
        if (off <= 0L || off + blockSize > fileLen) return null
        val buf = ByteArray(blockSize)
        raf.seek(off)
        raf.readFully(buf)
        if (ByteReader.u32Le(buf, 0) != EXT4_XATTR_MAGIC) return null
        return parseXattrEntries(buf, entriesOffset = 32, valueBaseOffset = 0)
    }

    private fun parseXattrEntries(buf: ByteArray, entriesOffset: Int, valueBaseOffset: Int): String? {
        var pos = entriesOffset
        var safety = 0
        while (pos + 16 <= buf.size && safety++ < 128) {
            val nameLen = ByteReader.u8(buf, pos)
            val nameIndex = ByteReader.u8(buf, pos + 1)
            val valueOff = ByteReader.u16Le(buf, pos + 2)
            val valueInum = ByteReader.u32Le(buf, pos + 4)
            val valueSize = ByteReader.u32Le(buf, pos + 8).toInt()
            if (nameLen == 0 && nameIndex == 0 && valueOff == 0) break
            if (pos + 16 + nameLen > buf.size) break
            val name = buf.copyOfRange(pos + 16, pos + 16 + nameLen).toString(Charsets.UTF_8)
            if (nameIndex == EXT4_XATTR_INDEX_SECURITY && name == "selinux" && valueInum == 0L && valueSize in 1..4096) {
                val vStart = valueBaseOffset + valueOff
                if (vStart >= 0 && vStart + valueSize <= buf.size) {
                    val end = (vStart until vStart + valueSize).firstOrNull { buf[it] == 0.toByte() } ?: (vStart + valueSize)
                    return buf.copyOfRange(vStart, end).toString(Charsets.UTF_8)
                }
            }
            val entryLen = (16 + nameLen + 3) and 3.inv()
            pos += entryLen
        }
        return null
    }

    private fun readSymlinkTarget(raf: RandomAccessFile, sb: SuperMeta, fileLen: Long, inode: ParsedInode): String {
        val len = inode.size.toInt().coerceIn(0, 4096)
        if (len == 0) return ""
        return if ((inode.flags and EXT4_EXTENTS_FL) == 0L && len <= 60) {
            inode.iBlock.copyOfRange(0, len).toString(Charsets.UTF_8)
        } else {
            readInodeSmallBytes(raf, sb, fileLen, inode, 4096).toString(Charsets.UTF_8)
        }
    }

    private fun readInodeSmallBytes(
        raf: RandomAccessFile,
        sb: SuperMeta,
        fileLen: Long,
        inode: ParsedInode,
        maxCap: Int
    ): ByteArray {
        val size = minOf(inode.size, maxCap.toLong()).toInt().coerceAtLeast(0)
        if (size == 0) return ByteArray(0)
        val out = ByteArray(size)
        ExtInodeInputStream(raf, sb, fileLen, inode).use { inp ->
            var pos = 0
            while (pos < size) {
                val n = inp.read(out, pos, size - pos)
                if (n <= 0) break
                pos += n
            }
            return if (pos == size) out else out.copyOf(pos)
        }
    }

    private data class DirChild(val inode: Long, val fileType: Int, val name: String)

    private fun parseDirectoryEntries(dirData: ByteArray, maxInode: Long): List<DirChild> {
        val out = mutableListOf<DirChild>()
        var pos = 0
        while (pos + 8 <= dirData.size) {
            val ino = ByteReader.u32Le(dirData, pos)
            val recLen = ByteReader.u16Le(dirData, pos + 4)
            val nameLen = ByteReader.u8(dirData, pos + 6)
            val fileType = ByteReader.u8(dirData, pos + 7)
            if (recLen < 8 || pos + recLen > dirData.size) break
            if (ino in 1L..maxInode && nameLen > 0 && 8 + nameLen <= recLen) {
                val name = dirData.copyOfRange(pos + 8, pos + 8 + nameLen).toString(Charsets.UTF_8)
                out += DirChild(ino, fileType, name)
            }
            pos += recLen
        }
        return out
    }

    /**
     * Streaming InputStream over an EXT2/3/4 inode supporting both EXT4 extent trees (depth 0..4,
     * including sparse/unwritten holes) and EXT2/3 direct + indirect block pointers.
     */
    private class ExtInodeInputStream(
        private val raf: RandomAccessFile,
        private val sb: SuperMeta,
        private val fileLen: Long,
        private val inode: ParsedInode
    ) : InputStream() {

        private data class ExtentRun(val logicalBlock: Long, val blockCount: Int, val physicalBlock: Long, val zeroFill: Boolean)

        private val extents: List<ExtentRun>? = if ((inode.flags and EXT4_EXTENTS_FL) != 0L) {
            collectExtents(inode.iBlock, 0)
        } else {
            null
        }
        private val ptrsPerBlock = sb.blockSize / 4
        private val blockCache = ByteArray(sb.blockSize)
        private val oneByte = ByteArray(1)
        private var ptrTableCacheBlock = -1L
        private var ptrTableCache: ByteArray? = null
        private var cachedLogicalBlock = -1L
        private var cursor = 0L

        override fun read(): Int {
            return if (read(oneByte, 0, 1) == 1) (oneByte[0].toInt() and 0xFF) else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (cursor >= inode.size) return -1
            if (len == 0) return 0
            val want = minOf(len.toLong(), inode.size - cursor).toInt()
            var copied = 0
            while (copied < want) {
                val blkIdx = cursor / sb.blockSize
                val blkOff = (cursor % sb.blockSize).toInt()
                if (blkIdx != cachedLogicalBlock) {
                    loadLogicalBlock(blkIdx)
                    cachedLogicalBlock = blkIdx
                }
                val take = minOf(want - copied, sb.blockSize - blkOff)
                System.arraycopy(blockCache, blkOff, b, off + copied, take)
                cursor += take
                copied += take
            }
            return copied
        }

        private fun loadLogicalBlock(logicalBlk: Long) {
            val phys = resolvePhysicalBlock(logicalBlk)
            if (phys <= 0L) {
                java.util.Arrays.fill(blockCache, 0.toByte())
                return
            }
            val byteOff = phys * sb.blockSize.toLong()
            if (byteOff + sb.blockSize > fileLen) {
                java.util.Arrays.fill(blockCache, 0.toByte())
                val avail = (fileLen - byteOff).coerceIn(0L, sb.blockSize.toLong()).toInt()
                if (avail > 0) {
                    raf.seek(byteOff)
                    raf.readFully(blockCache, 0, avail)
                }
            } else {
                raf.seek(byteOff)
                raf.readFully(blockCache)
            }
        }

        private fun resolvePhysicalBlock(logicalBlk: Long): Long {
            val exts = extents
            if (exts != null) {
                // Binary search
                var lo = 0
                var hi = exts.lastIndex
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    val e = exts[mid]
                    if (logicalBlk < e.logicalBlock) {
                        hi = mid - 1
                    } else if (logicalBlk >= e.logicalBlock + e.blockCount) {
                        lo = mid + 1
                    } else {
                        return if (e.zeroFill) 0L else e.physicalBlock + (logicalBlk - e.logicalBlock)
                    }
                }
                return 0L
            }

            // Classic EXT2/3 direct + indirect blocks
            val iBlk = inode.iBlock
            if (logicalBlk < 12L) {
                return ByteReader.u32Le(iBlk, logicalBlk.toInt() * 4)
            }
            var rem = logicalBlk - 12L
            val ppb = ptrsPerBlock.toLong()
            if (rem < ppb) {
                val ind = ByteReader.u32Le(iBlk, 12 * 4)
                return readPtrAt(ind, rem.toInt())
            }
            rem -= ppb
            if (rem < ppb * ppb) {
                val dind = ByteReader.u32Le(iBlk, 13 * 4)
                val blk1 = readPtrAt(dind, (rem / ppb).toInt())
                return readPtrAt(blk1, (rem % ppb).toInt())
            }
            rem -= ppb * ppb
            val tind = ByteReader.u32Le(iBlk, 14 * 4)
            val blk1 = readPtrAt(tind, (rem / (ppb * ppb)).toInt())
            val blk2 = readPtrAt(blk1, ((rem / ppb) % ppb).toInt())
            return readPtrAt(blk2, (rem % ppb).toInt())
        }

        private fun readPtrAt(tableBlock: Long, index: Int): Long {
            if (tableBlock <= 0L || index !in 0 until ptrsPerBlock) return 0L
            val blockStartOff = tableBlock * sb.blockSize.toLong()
            if (blockStartOff + index * 4L + 4L > fileLen) return 0L
            if (ptrTableCacheBlock != tableBlock || ptrTableCache == null) {
                val tbl = ptrTableCache ?: ByteArray(sb.blockSize).also { ptrTableCache = it }
                val avail = minOf(sb.blockSize.toLong(), fileLen - blockStartOff).toInt()
                raf.seek(blockStartOff)
                raf.readFully(tbl, 0, avail)
                if (avail < tbl.size) java.util.Arrays.fill(tbl, avail, tbl.size, 0.toByte())
                ptrTableCacheBlock = tableBlock
            }
            return ByteReader.u32Le(ptrTableCache!!, index * 4)
        }

        private fun collectExtents(nodeBuf: ByteArray, depthGuard: Int): List<ExtentRun> {
            if (depthGuard > MAX_EXTENT_DEPTH || nodeBuf.size < 12) return emptyList()
            val magic = ByteReader.u16Le(nodeBuf, 0)
            if (magic != EXT4_EXTENT_MAGIC) return emptyList()
            val entries = ByteReader.u16Le(nodeBuf, 2)
            val depth = ByteReader.u16Le(nodeBuf, 6)
            val maxPossible = (nodeBuf.size - 12) / 12
            val count = minOf(entries, maxPossible)
            val out = mutableListOf<ExtentRun>()

            if (depth == 0) {
                for (i in 0 until count) {
                    val o = 12 + i * 12
                    val lBlk = ByteReader.u32Le(nodeBuf, o)
                    val rawLen = ByteReader.u16Le(nodeBuf, o + 4)
                    val unwritten = rawLen > 32768
                    val len = if (unwritten) rawLen - 32768 else rawLen
                    val startHi = ByteReader.u16Le(nodeBuf, o + 6).toLong()
                    val startLo = ByteReader.u32Le(nodeBuf, o + 8)
                    val phys = (startHi shl 32) or startLo
                    if (len > 0) out += ExtentRun(lBlk, len, phys, unwritten)
                }
            } else {
                for (i in 0 until count) {
                    val o = 12 + i * 12
                    val leafLo = ByteReader.u32Le(nodeBuf, o + 4)
                    val leafHi = ByteReader.u16Le(nodeBuf, o + 8).toLong()
                    val childBlk = (leafHi shl 32) or leafLo
                    val childOff = childBlk * sb.blockSize.toLong()
                    if (childOff > 0L && childOff + sb.blockSize <= fileLen) {
                        val childBuf = ByteArray(sb.blockSize)
                        raf.seek(childOff)
                        raf.readFully(childBuf)
                        out += collectExtents(childBuf, depthGuard + 1)
                    }
                }
            }
            return out
        }
    }

    // --- Writer Helpers ---

    private fun normalizeSourceTree(sources: List<ExtPackSource>): List<ExtPackSource> {
        val byPath = linkedMapOf<String, ExtPackSource>()
        for (src in sources) {
            val clean = src.relativePath.replace('\\', '/').trim('/')
            if (clean.isEmpty() || clean == "." || clean == ".." || clean == MANIFEST_FILE_NAME) continue
            // Ensure implicit parent directories exist before children
            val parts = clean.split('/')
            var acc = ""
            for (i in 0 until parts.lastIndex) {
                acc = if (acc.isEmpty()) parts[i] else "$acc/${parts[i]}"
                if (acc !in byPath) {
                    byPath[acc] = ExtPackSource(acc, ExtEntryType.DIRECTORY, 0b111_101_101, 0, 0)
                }
            }
            byPath[clean] = src.copy(relativePath = clean)
        }
        return byPath.values.toList()
    }

    private fun buildDirectoryBlocks(
        selfIno: Int,
        parentIno: Int,
        children: List<Triple<Int, String, Int>>,
        blockSize: Int
    ): ByteArray {
        val rawEntries = mutableListOf<Triple<Int, String, Int>>()
        rawEntries += Triple(selfIno, ".", 2)
        rawEntries += Triple(parentIno, "..", 2)
        rawEntries += children

        val blocks = mutableListOf<ByteArray>()
        var currentBlock = ByteArray(blockSize)
        var pos = 0
        var lastEntryStart = -1

        for ((ino, name, ft) in rawEntries) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val needed = ((8 + nameBytes.size + 3) and 3.inv())
            if (pos + needed > blockSize) {
                // Stretch last entry of current block to block end
                if (lastEntryStart >= 0) {
                    val stretch = blockSize - lastEntryStart
                    ByteBuffer.wrap(currentBlock).order(ByteOrder.LITTLE_ENDIAN).putShort(lastEntryStart + 4, stretch.toShort())
                }
                blocks += currentBlock
                currentBlock = ByteArray(blockSize)
                pos = 0
                lastEntryStart = -1
            }
            val bb = ByteBuffer.wrap(currentBlock).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(pos + 0, ino)
            bb.putShort(pos + 4, needed.toShort())
            currentBlock[pos + 6] = nameBytes.size.toByte()
            currentBlock[pos + 7] = ft.toByte()
            System.arraycopy(nameBytes, 0, currentBlock, pos + 8, nameBytes.size)
            lastEntryStart = pos
            pos += needed
        }
        if (lastEntryStart >= 0) {
            val stretch = blockSize - lastEntryStart
            ByteBuffer.wrap(currentBlock).order(ByteOrder.LITTLE_ENDIAN).putShort(lastEntryStart + 4, stretch.toShort())
        }
        blocks += currentBlock

        val out = ByteArray(blocks.size * blockSize)
        blocks.forEachIndexed { idx, blk -> System.arraycopy(blk, 0, out, idx * blockSize, blockSize) }
        return out
    }

    private fun allocateMultiRunBytes(
        raf: RandomAccessFile,
        blockSize: Int,
        neededBlocks: Long,
        bytes: ByteArray,
        allocateRun: (Long) -> Pair<Long, Long>
    ): List<Triple<Long, Int, Long>> {
        val extents = mutableListOf<Triple<Long, Int, Long>>()
        var rem = neededBlocks
        var lBlk = 0L
        var byteOff = 0
        while (rem > 0L) {
            val want = minOf(rem, 32768L)
            val (phys, got) = allocateRun(want)
            val writeLen = minOf(bytes.size - byteOff, (got * blockSize).toInt())
            if (writeLen > 0) {
                raf.seek(phys * blockSize.toLong())
                raf.write(bytes, byteOff, writeLen)
            }
            extents += Triple(lBlk, got.toInt(), phys)
            lBlk += got
            byteOff += (got * blockSize).toInt()
            rem -= got
        }
        return extents
    }

    private fun writeSelinuxXattrBlock(raf: RandomAccessFile, blockSize: Int, blk: Long, ctx: String, refCount: Int) {
        val block = ByteArray(blockSize)
        val bb = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
        val nameBytes = "selinux".toByteArray(Charsets.UTF_8)
        val valBytes = ctx.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val alignedVal = (valBytes.size + 3) and 3.inv()
        val valOffset = blockSize - alignedVal

        bb.putInt(0, EXT4_XATTR_MAGIC.toInt())
        bb.putInt(4, refCount)
        bb.putInt(8, 1) // h_blocks

        // Entry at offset 32
        block[32] = nameBytes.size.toByte()
        block[33] = EXT4_XATTR_INDEX_SECURITY.toByte()
        bb.putShort(34, valOffset.toShort())
        bb.putInt(36, 0) // e_value_inum
        bb.putInt(40, valBytes.size)
        System.arraycopy(nameBytes, 0, block, 48, nameBytes.size)
        System.arraycopy(valBytes, 0, block, valOffset, valBytes.size)

        raf.seek(blk * blockSize.toLong())
        raf.write(block)
    }

    private fun buildSuperblockBytes(
        inodesCount: Long,
        blocksCount: Long,
        freeBlocks: Long,
        freeInodes: Long,
        blocksPerGroup: Long,
        inodesPerGroup: Long,
        inodeSize: Int,
        volumeName: String,
        uuidBytes: ByteArray,
        hasXattr: Boolean
    ): ByteArray {
        val sb = ByteArray(1024)
        val bb = ByteBuffer.wrap(sb).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x00, inodesCount.toInt())
        bb.putInt(0x04, blocksCount.toInt())
        bb.putInt(0x08, 0)
        bb.putInt(0x0C, freeBlocks.toInt())
        bb.putInt(0x10, freeInodes.toInt())
        bb.putInt(0x14, 0) // s_first_data_block = 0 for 4096B blocks
        bb.putInt(0x18, 2) // 1024 << 2 = 4096
        bb.putInt(0x1C, 2)
        bb.putInt(0x20, blocksPerGroup.toInt())
        bb.putInt(0x24, blocksPerGroup.toInt())
        bb.putInt(0x28, inodesPerGroup.toInt())
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        bb.putInt(0x2C, nowSec)
        bb.putInt(0x30, nowSec)
        bb.putShort(0x36, (-1).toShort())
        bb.putShort(0x38, EXT_MAGIC.toShort())
        bb.putShort(0x3A, 1) // clean
        bb.putShort(0x3C, 1)
        bb.putInt(0x40, nowSec)
        bb.putInt(0x4C, 1) // dynamic rev
        bb.putInt(0x54, 11) // s_first_ino
        bb.putShort(0x58, inodeSize.toShort())
        bb.putInt(0x5C, (if (hasXattr) EXT4_FEATURE_COMPAT_EXT_ATTR else 0L).toInt())
        bb.putInt(0x60, (EXT4_FEATURE_INCOMPAT_FILETYPE or EXT4_FEATURE_INCOMPAT_EXTENTS).toInt())
        bb.putInt(0x64, (EXT4_FEATURE_RO_COMPAT_SPARSE_SUPER or EXT4_FEATURE_RO_COMPAT_LARGE_FILE or EXT4_FEATURE_RO_COMPAT_EXTRA_ISIZE).toInt())
        System.arraycopy(uuidBytes, 0, sb, 0x68, minOf(16, uuidBytes.size))
        val vol = volumeName.take(16).toByteArray(Charsets.UTF_8)
        System.arraycopy(vol, 0, sb, 0x78, minOf(16, vol.size))
        bb.putShort(0xFE, 32)
        bb.putShort(0x100, 32)
        bb.putShort(0x102, 32)
        return sb
    }

    private fun writeExtentHeader(buf: ByteArray, off: Int, entries: Int, max: Int, depth: Int) {
        val bb = ByteBuffer.wrap(buf, off, 12).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(EXT4_EXTENT_MAGIC.toShort())
        bb.putShort(entries.toShort())
        bb.putShort(max.toShort())
        bb.putShort(depth.toShort())
        bb.putInt(0)
    }

    private fun writeExtentLeaf(buf: ByteArray, off: Int, logicalBlk: Long, len: Int, physStart: Long) {
        val bb = ByteBuffer.wrap(buf, off, 12).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(logicalBlk.toInt())
        bb.putShort(len.toShort())
        bb.putShort((physStart ushr 32).toShort())
        bb.putInt((physStart and 0xFFFFFFFFL).toInt())
    }

    private fun writeExtentIndex(buf: ByteArray, off: Int, logicalBlk: Long, leafBlk: Long) {
        val bb = ByteBuffer.wrap(buf, off, 12).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(logicalBlk.toInt())
        bb.putInt((leafBlk and 0xFFFFFFFFL).toInt())
        bb.putShort((leafBlk ushr 32).toShort())
        bb.putShort(0)
    }

    private fun hasBackupSuper(group: Int): Boolean {
        if (group <= 1) return true
        return isPowerOf(group, 3) || isPowerOf(group, 5) || isPowerOf(group, 7)
    }

    private fun isPowerOf(value: Int, base: Int): Boolean {
        var v = value
        if (v < base) return false
        while (v % base == 0) v /= base
        return v == 1
    }

    private fun setBit(bitmap: ByteArray, index: Int) {
        val byteIdx = index ushr 3
        if (byteIdx in bitmap.indices) {
            bitmap[byteIdx] = (bitmap[byteIdx].toInt() or (1 shl (index and 7))).toByte()
        }
    }

    private fun testBit(bitmap: ByteArray, index: Int): Boolean {
        val byteIdx = index ushr 3
        return byteIdx in bitmap.indices && ((bitmap[byteIdx].toInt() and (1 shl (index and 7))) != 0)
    }

    private fun formatUuid(sb: ByteArray, off: Int): String = buildString {
        for (i in 0 until 16) {
            if (i == 4 || i == 6 || i == 8 || i == 10) append('-')
            append(String.format(Locale.US, "%02x", ByteReader.u8(sb, off + i)))
        }
    }

    private fun buildManifestJson(
        volumeName: String,
        blockSize: Int,
        wasSparse: Boolean,
        entries: List<Pair<ExtFsEntryInfo, String?>>
    ): String = buildString {
        appendLine("{")
        appendLine("  \"product\": \"XNEON FORGIX\",")
        appendLine("  \"volumeName\": \"${jsonEsc(volumeName)}\",")
        appendLine("  \"blockSize\": $blockSize,")
        appendLine("  \"wasSparse\": $wasSparse,")
        appendLine("  \"entries\": [")
        entries.forEachIndexed { idx, (e, sha) ->
            append("    {")
            append("\"path\": \"${jsonEsc(e.path)}\", ")
            append("\"type\": \"${e.type.name}\", ")
            append("\"modeOctal\": \"${e.modeOctal}\", ")
            append("\"uid\": ${e.uid}, ")
            append("\"gid\": ${e.gid}, ")
            append("\"sizeBytes\": ${e.sizeBytes}")
            e.selinuxContext?.let { append(", \"selinuxContext\": \"${jsonEsc(it)}\"") }
            e.symlinkTarget?.let { append(", \"symlinkTarget\": \"${jsonEsc(it)}\"") }
            sha?.let { append(", \"sha256\": \"$it\"") }
            append("}")
            if (idx < entries.lastIndex) append(",")
            appendLine()
        }
        appendLine("  ]")
        append("}")
    }

    private fun jsonEsc(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun extractJsonStringField(obj: String, key: String): String? {
        val pattern = "\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"".toRegex()
        val match = pattern.find(obj) ?: return null
        return match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\\\", "\\")
    }

    private fun extractJsonLongField(obj: String, key: String): Long? {
        val pattern = "\"$key\"\\s*:\\s*(-?\\d+)".toRegex()
        return pattern.find(obj)?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun extractJsonBoolField(obj: String, key: String): Boolean? {
        val pattern = "\"$key\"\\s*:\\s*(true|false)".toRegex()
        return pattern.find(obj)?.groupValues?.get(1)?.toBooleanStrictOrNull()
    }

    private fun findMatchingBrace(s: String, openIdx: Int, limit: Int): Int {
        var depth = 0
        var inStr = false
        var esc = false
        for (i in openIdx..limit) {
            val c = s[i]
            if (esc) {
                esc = false; continue
            }
            if (c == '\\' && inStr) {
                esc = true; continue
            }
            if (c == '"') {
                inStr = !inStr; continue
            }
            if (!inStr) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun invalidReport(reason: String) = ExtImageReport(
        valid = false,
        filesystemVariant = "Unsupported / Non-EXT",
        volumeName = "",
        uuid = "",
        blockSize = 0,
        blocksCount = 0L,
        freeBlocksCount = 0L,
        inodesCount = 0L,
        inodeSize = 0,
        totalImageBytes = 0L,
        hasExtents = false,
        has64Bit = false,
        hasJournal = false,
        directoryCount = 0,
        regularFileCount = 0,
        symlinkCount = 0,
        entries = emptyList(),
        truncatedListing = false,
        supportsUnpack = false,
        supportsRepack = false,
        warnings = listOf(reason)
    )
}
