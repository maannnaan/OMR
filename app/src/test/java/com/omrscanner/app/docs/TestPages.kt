package com.omrscanner.app.docs

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.Random
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Pages for the document tests, drawn with android.graphics (which Paparazzi's layoutlib provides on the JVM):
 * running text in Bangla (Kalpurush, the font of the Pythagoras site) or English, with headings, paragraphs
 * and, when asked, a ruled table. Then "photographed": uneven light, a shadow, tinted paper, blur and noise.
 */
object TestPages {

    val bangla: Typeface by lazy { Typeface.createFromFile(File("src/test/resources/fonts/Kalpurush-Regular.ttf")) }

    private const val BN = "বল প্রয়োগে কোনো বস্তুর অবস্থার পরিবর্তন ঘটে। নিউটনের প্রথম সূত্র অনুযায়ী বাহ্যিক বল প্রয়োগ না করলে " +
        "স্থির বস্তু স্থির থাকে এবং গতিশীল বস্তু সুষম দ্রুতিতে সরলপথে চলতে থাকে। ত্বরণ হলো বেগ পরিবর্তনের হার। একটি " +
        "ত্রিভুজের তিন কোণের সমষ্টি দুই সমকোণ। পিথাগোরাসের উপপাদ্য অনুসারে সমকোণী ত্রিভুজের অতিভুজের উপর অঙ্কিত " +
        "বর্গক্ষেত্রের ক্ষেত্রফল অপর দুই বাহুর উপর অঙ্কিত বর্গক্ষেত্রদ্বয়ের ক্ষেত্রফলের সমষ্টির সমান। আমাদের দেশের " +
        "নদীগুলো বর্ষাকালে পানিতে ভরে যায়। ছাত্রছাত্রীরা নিয়মিত পড়াশোনা করলে পরীক্ষায় ভালো ফল করে। শিক্ষক " +
        "শ্রেণিকক্ষে প্রশ্নের উত্তর বুঝিয়ে দেন। সালোকসংশ্লেষণ প্রক্রিয়ায় সবুজ উদ্ভিদ সূর্যের আলো ব্যবহার করে খাদ্য " +
        "তৈরি করে। বাংলাদেশের জাতীয় ফুল শাপলা এবং জাতীয় ফল কাঁঠাল। মৌলিক সংখ্যা কেবল এক এবং সেই সংখ্যা দ্বারা " +
        "বিভাজ্য। রসায়নে পরমাণুর গঠন ও ইলেকট্রন বিন্যাস জানা প্রয়োজন। কৃষি আমাদের অর্থনীতির মূল ভিত্তি।"

    private const val EN = "The quick brown fox jumps over the lazy dog. Newton's first law states that an object at rest " +
        "stays at rest and an object in motion stays in motion with the same speed and in the same direction unless " +
        "acted upon by an unbalanced force. The square of the hypotenuse is equal to the sum of the squares of the " +
        "other two sides. Students should bring their admit cards, a black pen and a calculator to the examination " +
        "hall. Photosynthesis is the process by which green plants use sunlight to make food from carbon dioxide " +
        "and water. Bangladesh is a land of rivers, and the Padma, the Meghna and the Jamuna carry silt down to the " +
        "Bay of Bengal. Write the answers to any five questions; all questions carry equal marks. Velocity is the " +
        "rate of change of displacement, while acceleration is the rate of change of velocity with time."

    const val A4_W_IN = 8.27
    const val A4_H_IN = 11.69

    /**
     * An A4 page of running text at [dpi], white paper, as RGB. [pt] is the body text size in points; [script]
     * "bn" or "en". With [table], a ruled table sits in the middle of the page; with [bar], a solid black band
     * like a thick heading rule (for the hollow-stroke check). At most [maxLines] lines of body text.
     */
    fun text(
        script: String, pt: Float, seed: Long, dpi: Int = 150, heading: Boolean = true, table: Boolean = false, bar: Boolean = false,
        maxLines: Int = Int.MAX_VALUE,
    ): Mat {
        val w = (A4_W_IN * dpi).roundToInt()
        val h = (A4_H_IN * dpi).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val rnd = Random(seed)
        val size = pt / 72f * dpi
        val face = if (script == "bn") bangla else Typeface.SERIF
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 20, 24); textSize = size; typeface = face }
        val margin = 0.8f * dpi
        val right = w - margin
        var y = margin + size
        if (heading) {
            val head = Paint(body).apply { textSize = size * 1.7f; isFakeBoldText = true }
            c.drawText(if (script == "bn") "অধ্যায় ৩: বল ও গতি" else "Chapter 3: Force and Motion", margin, y + size * 0.7f, head)
            y += size * 3f
        }
        if (bar) {
            val ink = Paint().apply { color = Color.rgb(15, 15, 18) }
            c.drawRect(margin, y, right, y + 0.3f * dpi, ink)
            y += 0.3f * dpi + size * 2f
        }
        val words = (if (script == "bn") BN else EN).split(' ')
        var wi = rnd.nextInt(words.size)
        val lineGap = size * (1.45f + rnd.nextFloat() * 0.25f)
        val tableAt = if (table) h * 0.45f else Float.MAX_VALUE
        var tableDone = false
        var drawn = 0
        while (y < h - margin && drawn < maxLines) {
            if (!tableDone && y > tableAt) {
                y = drawTable(c, margin, right, y, size, face) + lineGap
                tableDone = true
                continue
            }
            // A paragraph: a few full lines, a short last one, then a little space.
            val lines = 3 + rnd.nextInt(5)
            for (li in 0 until lines) {
                if (y >= h - margin || drawn >= maxLines) break
                drawn++
                val last = li == lines - 1
                val limit = if (last) margin + (right - margin) * (0.3f + rnd.nextFloat() * 0.5f) else right
                val sb = StringBuilder()
                while (true) {
                    val next = words[wi % words.size]
                    val trial = if (sb.isEmpty()) next else "$sb $next"
                    if (margin + body.measureText(trial) > limit) break
                    sb.clear(); sb.append(trial)
                    wi++
                }
                c.drawText(sb.toString(), if (li == 0) margin + size * 1.5f else margin, y, body)
                y += lineGap
            }
            y += lineGap * 0.5f
        }
        return toMat(bmp).also { bmp.recycle() }
    }

    private fun drawTable(c: Canvas, left: Float, right: Float, top: Float, size: Float, face: Typeface): Float {
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 30, 30); strokeWidth = size * 0.08f; style = Paint.Style.STROKE }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 20, 24); textSize = size * 0.9f; typeface = face }
        val rows = 5; val cols = 4
        val rh = size * 1.8f
        val cw = (right - left) / cols
        for (r in 0..rows) c.drawLine(left, top + r * rh, right, top + r * rh, rule)
        for (k in 0..cols) c.drawLine(left + k * cw, top, left + k * cw, top + rows * rh, rule)
        for (r in 0 until rows) for (k in 0 until cols) c.drawText("${r * cols + k + 1}.${(r + k) % 7}", left + k * cw + size * 0.4f, top + r * rh + rh * 0.68f, text)
        return top + rows * rh
    }

    /** The bitmap as an RGB Mat. */
    fun toMat(bmp: Bitmap): Mat {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val bytes = ByteArray(w * h * 3)
        for (i in px.indices) {
            val p = px[i]
            bytes[i * 3] = (p shr 16).toByte(); bytes[i * 3 + 1] = (p shr 8).toByte(); bytes[i * 3 + 2] = p.toByte()
        }
        return Mat(h, w, CvType.CV_8UC3).apply { put(0, 0, bytes) }
    }

    /** How a phone sees a page: light falling off across it, a soft shadow, paper of [tint], blur and noise. */
    data class Light(
        val tint: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
        val fall: Double = 0.0,
        val shadow: Double = 1.0,
        val blur: Double = 0.0,
        val noise: Double = 0.0,
    )

    fun photograph(page: Mat, l: Light, rnd: Random): Mat {
        val w = page.cols(); val h = page.rows()
        val src = ByteArray(w * h * 3)
        page.get(0, 0, src)
        val out = ByteArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            // Brightest at the top left, falling off towards the bottom right; a shadow's soft edge across the lower right.
            var light = 1.0 - l.fall * (0.6 * x / w + 0.4 * y / h)
            if (l.shadow < 1.0) {
                val d = (x - w * 0.62) + (y - h * 0.55) * 0.7
                light *= 1 - (1 - l.shadow) / (1 + exp(-d / (w * 0.02)))
            }
            for (ch in 0 until 3) {
                val i = (y * w + x) * 3 + ch
                val v = (src[i].toInt() and 255) * light * l.tint[ch]
                out[i] = v.roundToInt().coerceIn(0, 255).toByte()
            }
        }
        val m = Mat(h, w, CvType.CV_8UC3)
        m.put(0, 0, out)
        if (l.blur > 0) Imgproc.GaussianBlur(m, m, Size(0.0, 0.0), l.blur)
        if (l.noise > 0) {
            m.get(0, 0, out)
            for (i in out.indices) out[i] = ((out[i].toInt() and 255) + rnd.nextGaussian() * l.noise).roundToInt().coerceIn(0, 255).toByte()
            m.put(0, 0, out)
        }
        return m
    }

    /**
     * [page] lying on a darker [desk] surface, seen at a slant: its corners at [corners] (pixels, clockwise from
     * the top left) in a [fw] × [fh] picture.
     */
    fun onDesk(page: Mat, corners: List<Point>, fw: Int, fh: Int, desk: DoubleArray, rnd: Random): Mat {
        val bg = Mat(fh, fw, CvType.CV_8UC3)
        val bytes = ByteArray(fw * fh * 3)
        for (y in 0 until fh) for (x in 0 until fw) {
            // Wood-ish: slow stripes and grain.
            val grain = 14 * kotlin.math.sin(y * 0.05 + kotlin.math.sin(x * 0.01) * 3) + rnd.nextGaussian() * 6
            for (ch in 0 until 3) bytes[(y * fw + x) * 3 + ch] = (desk[ch] + grain).roundToInt().coerceIn(0, 255).toByte()
        }
        bg.put(0, 0, bytes)
        val from = MatOfPoint2f(
            Point(0.0, 0.0), Point(page.cols() - 1.0, 0.0), Point(page.cols() - 1.0, page.rows() - 1.0), Point(0.0, page.rows() - 1.0),
        )
        val to = MatOfPoint2f(*corners.toTypedArray())
        val m = Imgproc.getPerspectiveTransform(from, to)
        Imgproc.warpPerspective(page, bg, m, Size(fw.toDouble(), fh.toDouble()), Imgproc.INTER_AREA, Core.BORDER_TRANSPARENT)
        from.release(); to.release(); m.release()
        return bg
    }

    fun gray(m: Mat): Mat = Mat().also { if (m.channels() == 1) m.copyTo(it) else Imgproc.cvtColor(m, it, Imgproc.COLOR_RGB2GRAY) }

    fun bytes(m: Mat): ByteArray = ByteArray((m.total() * m.channels()).toInt()).also { m.get(0, 0, it) }
}
