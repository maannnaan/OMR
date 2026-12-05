package com.omrscanner.app.docs

import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater

/** A picture to put on a PDF page, already compressed as the PDF will hold it. */
sealed class PdfImage(val width: Int, val height: Int) {

    /** What the picture adds to the file. */
    abstract val bytes: Int

    /** JPEG data, which the PDF holds unchanged (a viewer decodes it itself). */
    class Jpeg(val data: ByteArray, width: Int, height: Int, val gray: Boolean) : PdfImage(width, height) {
        override val bytes get() = data.size
    }

    /**
     * One bit a pixel, 1 for white, each row packed into whole bytes, most significant bit first; each row then
     * stored as its difference from the row above (a PNG "Up" predictor: lines of text repeat from row to row,
     * so most of it comes out zero) and compressed ([flate], zlib). Black-and-white pages go in like this, at a
     * fraction of the size of the same page as a photograph.
     */
    class Bits(val flate: ByteArray, width: Int, height: Int) : PdfImage(width, height) {
        override val bytes get() = flate.size

        companion object {
            fun of(packed: ByteArray, width: Int, height: Int): Bits {
                val rowBytes = (width + 7) / 8
                val tagged = ByteArray((rowBytes + 1) * height)
                for (y in 0 until height) {
                    val o = y * (rowBytes + 1)
                    tagged[o] = 2 // Up
                    val r = y * rowBytes
                    for (i in 0 until rowBytes) {
                        val above = if (y == 0) 0 else packed[r - rowBytes + i].toInt()
                        tagged[o + 1 + i] = (packed[r + i].toInt() - above).toByte()
                    }
                }
                return Bits(PdfWriter.deflate(tagged), width, height)
            }
        }
    }
}

/**
 * Writes a PDF of pictures, one a page, straight to [out] as the pages come, so a long document is never held
 * in memory whole. Just what scanned pages need: a picture placed on each page, an optional page number in
 * Helvetica (one of the fonts every PDF viewer has, so none is embedded), and the document's title.
 *
 * Android's own PdfDocument stores every picture without loss, so a phone photo of a page costs megabytes;
 * here colour and grey pages keep their JPEG compression and black-and-white pages are stored at one bit a
 * pixel.
 */
class PdfWriter(out: OutputStream) {

    private val out = Counting(out)
    private val offsets = HashMap<Int, Long>()
    private val pageIds = ArrayList<Int>()
    private var lastId = 0
    private val pagesId: Int
    private val catalogId: Int
    private val fontId: Int
    private var finished = false

    init {
        // A comment of four bytes over 127 on the second line marks the file as binary for tools that guess.
        this.out.write("%PDF-1.4\n%".toByteArray(Charsets.ISO_8859_1))
        this.out.write(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
        catalogId = ++lastId
        pagesId = ++lastId
        fontId = ++lastId
        obj(catalogId, "<< /Type /Catalog /Pages $pagesId 0 R >>")
        obj(fontId, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
    }

    val pages: Int get() = pageIds.size

    /** Bytes written so far. */
    val size: Long get() = out.count

    /**
     * A page [width] × [height] points (1/72 inch) with [image] drawn into the box at ([x], [y]) — from the page's
     * bottom left, as PDF measures — [w] × [h] points, and [number] in small grey type centred near the foot.
     */
    fun page(width: Double, height: Double, image: PdfImage, x: Double, y: Double, w: Double, h: Double, number: String? = null) {
        check(!finished)
        val imageId = ++lastId
        val head = "/Type /XObject /Subtype /Image /Width ${image.width} /Height ${image.height}"
        when (image) {
            is PdfImage.Jpeg -> stream(
                imageId,
                "$head /ColorSpace ${if (image.gray) "/DeviceGray" else "/DeviceRGB"} /BitsPerComponent 8 /Filter /DCTDecode",
                image.data,
            )
            is PdfImage.Bits -> stream(
                imageId,
                "$head /ColorSpace /DeviceGray /BitsPerComponent 1 /Filter /FlateDecode " +
                    "/DecodeParms << /Predictor 15 /Colors 1 /BitsPerComponent 1 /Columns ${image.width} >>",
                image.flate,
            )
        }
        val content = StringBuilder("q ${n(w)} 0 0 ${n(h)} ${n(x)} ${n(y)} cm /Im0 Do Q\n")
        if (!number.isNullOrEmpty()) {
            val text = number.filter { it in ' '..'~' && it != '(' && it != ')' && it != '\\' }
            val tw = text.sumOf { helveticaWidth(it) } * NUMBER_SIZE / 1000.0
            content.append("BT /F1 ${n(NUMBER_SIZE)} Tf 0.42 g ${n((width - tw) / 2)} ${n(NUMBER_BASELINE)} Td ($text) Tj ET\n")
        }
        val contentId = ++lastId
        stream(contentId, "", content.toString().toByteArray(Charsets.ISO_8859_1))
        val pageId = ++lastId
        obj(
            pageId,
            "<< /Type /Page /Parent $pagesId 0 R /MediaBox [0 0 ${n(width)} ${n(height)}] " +
                "/Resources << /XObject << /Im0 $imageId 0 R >> /Font << /F1 $fontId 0 R >> >> /Contents $contentId 0 R >>",
        )
        pageIds += pageId
    }

    /** Ends the file: the page list, the title, and the table a viewer finds everything by. */
    fun finish(title: String? = null) {
        check(!finished)
        finished = true
        obj(pagesId, "<< /Type /Pages /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] /Count ${pageIds.size} >>")
        val infoId = ++lastId
        val info = StringBuilder("<< /Producer (OMR Scanner)")
        if (!title.isNullOrBlank()) info.append(" /Title ").append(textString(title))
        obj(infoId, info.append(" >>").toString())
        val xref = out.count
        val table = StringBuilder("xref\n0 ${lastId + 1}\n0000000000 65535 f \n")
        for (id in 1..lastId) table.append(String.format(Locale.US, "%010d 00000 n \n", offsets.getValue(id)))
        table.append("trailer\n<< /Size ${lastId + 1} /Root $catalogId 0 R /Info $infoId 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.write(table.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun obj(id: Int, body: String) {
        offsets[id] = out.count
        out.write("$id 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    private fun stream(id: Int, dict: String, data: ByteArray) {
        offsets[id] = out.count
        val d = if (dict.isEmpty()) "" else "$dict "
        out.write("$id 0 obj\n<< $d/Length ${data.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
        out.write(data)
        out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    private class Counting(o: OutputStream) : FilterOutputStream(o) {
        var count = 0L
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
    }

    companion object {
        const val NUMBER_SIZE = 9.0
        const val NUMBER_BASELINE = 13.0

        /** A number as PDF writes it: never in exponent form, at most two decimals. */
        fun n(v: Double): String {
            val s = String.format(Locale.US, "%.2f", v)
            return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }.let { if (it == "-0") "0" else it }
        }

        /** Text that may be in any script, as UTF-16 with its byte-order mark, written out in hex. */
        fun textString(s: String): String {
            val sb = StringBuilder("<FEFF")
            for (c in s) sb.append(String.format(Locale.US, "%04X", c.code))
            return sb.append('>').toString()
        }

        fun deflate(data: ByteArray): ByteArray {
            val d = Deflater(Deflater.BEST_COMPRESSION)
            d.setInput(data)
            d.finish()
            val out = java.io.ByteArrayOutputStream(data.size / 8 + 64)
            val buf = ByteArray(64 * 1024)
            while (!d.finished()) {
                val k = d.deflate(buf)
                out.write(buf, 0, k)
            }
            d.end()
            return out.toByteArray()
        }

        /** Helvetica's advance widths (in 1/1000 em) for what page numbers are made of. */
        private fun helveticaWidth(c: Char): Int = when (c) {
            in '0'..'9' -> 556
            ' ' -> 278
            '/', '.', ',' -> 278
            '-' -> 333
            else -> 556
        }
    }
}
