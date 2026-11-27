package keiyoushi.zip

import eu.kanade.tachiyomi.network.GET
import keiyoushi.network.get
import keiyoushi.utils.readLongLittleEndian
import keiyoushi.utils.readUIntLittleEndian
import keiyoushi.utils.readUShortLittleEndian
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.InflaterSource
import okio.Source
import okio.buffer
import java.io.EOFException
import java.io.IOException
import java.util.zip.Inflater

private const val EOCD_SIG = 0x06054b50L
private const val EOCD64_SIG = 0x06064b50L
private const val CDH_SIG = 0x02014b50L
private const val LFH_SIG = 0x04034b50L
private const val EOCD_MIN_LEN = 22
private const val EOCD64_MIN_LEN = 56
private const val CDH_MIN_LEN = 46
private const val LFH_MIN_LEN = 30
private const val METHOD_STORED = 0
private const val METHOD_DEFLATE = 8

private const val ZIP64_SENTINEL = 0xFFFFFFFFL
private const val ZIP64_EXTRA_ID = 0x0001

const val MAX_EOCD_SEARCH = EOCD_MIN_LEN + 0xFFFF + 1

const val MAX_LOCAL_FILE_HEADER = 512

class Eocd(
    val cdOffset: Long,
    val cdSize: Long,
    val recordOffset: Int,
)

class Entry(
    val name: String,
    val method: Int,
    val compressedSize: Long,
    val localHeaderOffset: Long,
)

fun dataRange(localHeaderOffset: Long, compressedSize: Long): LongRange = localHeaderOffset..localHeaderOffset + MAX_LOCAL_FILE_HEADER + compressedSize

val Entry.dataRange: LongRange
    get() = dataRange(localHeaderOffset, compressedSize)

class ZipDirectory(
    val entries: List<Entry>,
    val cdOffset: Long,
)

fun findEocd(tail: ByteArray): Eocd {
    for (i in tail.size - EOCD_MIN_LEN downTo 0) {
        if (tail.readUIntLittleEndian(i) != EOCD_SIG) continue
        val commentLen = tail.readUShortLittleEndian(i + 20)
        if (i + EOCD_MIN_LEN + commentLen != tail.size) continue

        var cdSize = tail.readUIntLittleEndian(i + 12)
        var cdOffset = tail.readUIntLittleEndian(i + 16)
        var recordOffset = i

        if (cdOffset == ZIP64_SENTINEL || cdSize == ZIP64_SENTINEL) {
            for (j in i - EOCD64_MIN_LEN downTo 0) {
                if (tail.readUIntLittleEndian(j) != EOCD64_SIG) continue
                cdSize = tail.readLongLittleEndian(j + 40)
                cdOffset = tail.readLongLittleEndian(j + 48)
                recordOffset = j
                break
            }
        }
        return Eocd(cdOffset, cdSize, recordOffset)
    }
    throw IllegalStateException("EOCD record not found")
}

fun parseCentralDirectory(cd: ByteArray): List<Entry> {
    val entries = ArrayList<Entry>()
    var p = 0
    while (p + CDH_MIN_LEN <= cd.size && cd.readUIntLittleEndian(p) == CDH_SIG) {
        val nameLen = cd.readUShortLittleEndian(p + 28)
        val extraLen = cd.readUShortLittleEndian(p + 30)
        val commentLen = cd.readUShortLittleEndian(p + 32)

        var compressedSize = cd.readUIntLittleEndian(p + 20)
        val uncompressedSize = cd.readUIntLittleEndian(p + 24)
        var localHeaderOffset = cd.readUIntLittleEndian(p + 42)

        if (compressedSize == ZIP64_SENTINEL || localHeaderOffset == ZIP64_SENTINEL || uncompressedSize == ZIP64_SENTINEL) {
            var z = zip64ExtraOffset(cd, p + CDH_MIN_LEN + nameLen, extraLen)
            if (z >= 0) {
                if (uncompressedSize == ZIP64_SENTINEL) z += 8
                if (compressedSize == ZIP64_SENTINEL) {
                    compressedSize = cd.readLongLittleEndian(z)
                    z += 8
                }
                if (localHeaderOffset == ZIP64_SENTINEL) {
                    localHeaderOffset = cd.readLongLittleEndian(z)
                }
            }
        }

        entries += Entry(
            name = String(cd, p + CDH_MIN_LEN, nameLen, Charsets.UTF_8),
            method = cd.readUShortLittleEndian(p + 10),
            compressedSize = compressedSize,
            localHeaderOffset = localHeaderOffset,
        )
        p += CDH_MIN_LEN + nameLen + extraLen + commentLen
    }
    return entries
}

private fun zip64ExtraOffset(cd: ByteArray, extraStart: Int, extraLen: Int): Int {
    var q = extraStart
    val end = extraStart + extraLen
    while (q + 4 <= end) {
        val id = cd.readUShortLittleEndian(q)
        val size = cd.readUShortLittleEndian(q + 2)
        if (id == ZIP64_EXTRA_ID) return q + 4
        q += 4 + size
    }
    return -1
}

fun readZipDirectory(totalSize: Long, fetch: (LongRange) -> BufferedSource): ZipDirectory {
    val tailStart = maxOf(0L, totalSize - MAX_EOCD_SEARCH)
    val tail = fetch(tailStart..<totalSize).use { it.readByteArray() }
    return readZipDirectory(tail, totalSize, fetch)
}

fun readZipDirectory(tail: ByteArray, totalSize: Long, fetch: (LongRange) -> BufferedSource): ZipDirectory {
    val tailStart = totalSize - tail.size
    val eocd = findEocd(tail)

    val zipStart = tailStart + eocd.recordOffset - eocd.cdSize - eocd.cdOffset
    val cdWithinTail = eocd.recordOffset - eocd.cdSize
    val cd = if (cdWithinTail >= 0) {
        val from = cdWithinTail.toInt()
        tail.copyOfRange(from, from + eocd.cdSize.toInt())
    } else {
        val cdStart = zipStart + eocd.cdOffset
        fetch(cdStart..<cdStart + eocd.cdSize).use { it.readByteArray() }
    }

    val entries = parseCentralDirectory(cd).let { list ->
        if (zipStart == 0L) list else list.map { Entry(it.name, it.method, it.compressedSize, zipStart + it.localHeaderOffset) }
    }
    return ZipDirectory(entries, zipStart + eocd.cdOffset)
}

fun readEntry(
    source: BufferedSource,
    compressedSize: Long,
    method: Int,
    decode: (BufferedSource) -> Source = { it },
): Source {
    require(method == METHOD_STORED || method == METHOD_DEFLATE) { "Unsupported ZIP method: $method" }
    skipLocalHeader(source)
    val payload = decode(source.fixedLength(compressedSize).buffer())
    return if (method == METHOD_DEFLATE) InflaterSource(payload, Inflater(true)) else payload
}

fun readZipEntry(
    entry: Entry,
    decode: (BufferedSource) -> Source = { it },
    fetch: (LongRange) -> BufferedSource,
): Source = readEntry(fetch(entry.dataRange), entry.compressedSize, entry.method, decode)

private fun skipLocalHeader(source: BufferedSource) {
    val header = source.readByteArray(LFH_MIN_LEN.toLong())
    require(header.readUIntLittleEndian(0) == LFH_SIG) { "Not a local file header" }
    source.skip((header.readUShortLittleEndian(26) + header.readUShortLittleEndian(28)).toLong())
}

fun Source.fixedLength(byteCount: Long): Source = FixedLengthSource(this, byteCount)

private class FixedLengthSource(
    delegate: Source,
    private var remaining: Long,
) : ForwardingSource(delegate) {
    override fun read(sink: Buffer, byteCount: Long): Long {
        if (remaining == 0L) return -1L
        val read = super.read(sink, minOf(byteCount, remaining))
        if (read == -1L) throw EOFException("Source ended $remaining byte(s) early")
        remaining -= read
        return read
    }
}

fun Request.Builder.range(range: LongRange): Request.Builder = header("Range", "bytes=${range.first}-${range.last}")

fun OkHttpClient.zipDirectory(url: String, headers: Headers): ZipDirectory {
    val response = newCall(GET(url, headers).newBuilder().header("Range", "bytes=-$MAX_EOCD_SEARCH").build()).execute()
    val total = response.header("Content-Range")?.substringAfterLast("/")?.toLongOrNull() ?: throw IOException("Missing or invalid Content-Range")
    return readZipDirectory(response.body.bytes(), total) { rangeSource(url, headers, it) }
}

suspend fun OkHttpClient.zipDirectoryAsync(url: String, headers: Headers): ZipDirectory {
    val rangeHeaders = headers.newBuilder().set("Range", "bytes=-$MAX_EOCD_SEARCH").build()
    val response = this.get(url, rangeHeaders)
    val total = response.header("Content-Range")?.substringAfterLast("/")?.toLongOrNull() ?: throw IOException("Missing or invalid Content-Range")
    return readZipDirectory(response.body.bytes(), total) { rangeSource(url, headers, it) }
}

fun OkHttpClient.readZipEntry(
    url: String,
    entry: Entry,
    headers: Headers,
    decode: (BufferedSource) -> Source = { it },
): Source = readZipEntry(entry, decode) { rangeSource(url, headers, it) }

private fun OkHttpClient.rangeSource(url: String, headers: Headers, range: LongRange): BufferedSource = newCall(GET(url, headers).newBuilder().range(range).build()).execute().body.source()
