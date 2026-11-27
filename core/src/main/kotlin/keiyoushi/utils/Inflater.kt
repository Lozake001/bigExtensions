package keiyoushi.utils

import okio.Buffer
import okio.InflaterSource
import okio.Source
import java.util.zip.Inflater

fun Source.inflate(nowrap: Boolean = false): Buffer = InflaterSource(this, Inflater(nowrap)).use { Buffer().apply { writeAll(it) } }

fun ByteArray.inflate(nowrap: Boolean = false): ByteArray = Buffer().write(this).inflate(nowrap).readByteArray()
