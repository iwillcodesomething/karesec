package com.karesec.app

import com.karesec.engine.Face
import com.karesec.engine.ImageOps
import com.karesec.engine.Rgb
import com.karesec.engine.Vision
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import kotlin.math.roundToInt

/**
 * OpenCV DNN ile cihaz üstü modeller (OpenCV Model Zoo, sabit commit; APK içinde gelir).
 * - MobileNetV2: sahne benzerliği için 1280 boyutlu özellik (sınıf etiketi kullanılmaz).
 * - YuNet: yüz VARLIĞI ve boyutu.
 * - SFace: yalnızca kullanıcının "Bu benim" dediği yüzle eşleşme. Başkalarının yüz özellikleri saklanmaz.
 * Ağ kullanılmaz; uygulamanın internet izni yoktur.
 */
class CvVision(embedModel: File?, faceModel: File?, sfaceModel: File?) : Vision {
    private val embedNet: Net? = embedModel?.takeIf { it.isFile }?.let { Dnn.readNet(it.absolutePath) }
    private val embedLayer: String? = embedNet?.layerNames?.lastOrNull { "GlobalAveragePool" in it }
    private val detector: FaceDetectorYN? = faceModel?.takeIf { it.isFile }?.let {
        FaceDetectorYN.create(it.absolutePath, "", Size(320.0, 320.0), 0.75f, 0.3f, 50)
    }
    private val recognizer: FaceRecognizerSF? = sfaceModel?.takeIf { it.isFile }?.let {
        FaceRecognizerSF.create(it.absolutePath, "")
    }
    private val lock = Any()

    override val hasEmbed get() = embedNet != null && embedLayer != null
    override val hasFaces get() = detector != null
    override val hasFaceId get() = detector != null && recognizer != null
    override val version: String
        get() = listOfNotNull("mnv2".takeIf { hasEmbed }, "yunet".takeIf { hasFaces }, "sface".takeIf { hasFaceId })
            .ifEmpty { listOf("none") }.joinToString("+")

    private fun bgr(img: Rgb): Mat {
        val bytes = ByteArray(img.w * img.h * 3)
        for (i in 0 until img.w * img.h) {
            bytes[i * 3] = img.b(i).toByte()
            bytes[i * 3 + 1] = img.g(i).toByte()
            bytes[i * 3 + 2] = img.r(i).toByte()
        }
        val m = Mat(img.h, img.w, CvType.CV_8UC3)
        m.put(0, 0, bytes)
        return m
    }

    override fun embed(img: Rgb): FloatArray? = synchronized(lock) {
        val net = embedNet ?: return null
        val layer = embedLayer ?: return null
        // Kısa kenar 256'ya, ortadan 224x224 kırpma; ImageNet ortalama/sapma ile normalize.
        val scale = 256.0 / minOf(img.w, img.h)
        val nw = maxOf(224, (img.w * scale).roundToInt())
        val nh = maxOf(224, (img.h * scale).roundToInt())
        val ch = (0..2).map { ImageOps.resizeArea(img.channel(it), img.w, img.h, nw, nh) }
        val x0 = (nw - 224) / 2
        val y0 = (nh - 224) / 2
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        val hwc = FloatArray(224 * 224 * 3)
        for (y in 0 until 224) for (x in 0 until 224) {
            val src = (y + y0) * nw + (x + x0)
            for (c in 0..2) hwc[(y * 224 + x) * 3 + c] = (ch[c][src] / 255f - mean[c]) / std[c]
        }
        val m = Mat(224, 224, CvType.CV_32FC3)
        m.put(0, 0, hwc)
        val blob = Dnn.blobFromImage(m, 1.0, Size(224.0, 224.0), Scalar(0.0, 0.0, 0.0), false, false, CvType.CV_32F)
        net.setInput(blob)
        val out = net.forward(layer)
        val v = FloatArray(out.total().toInt())
        out.get(IntArray(out.dims()), v)
        m.release(); blob.release(); out.release()
        return ImageOps.l2normalize(v)
    }

    override fun faces(img: Rgb): List<Face> = synchronized(lock) {
        val det = detector ?: return emptyList()
        val m = bgr(img)
        det.setInputSize(Size(img.w.toDouble(), img.h.toDouble()))
        val out = Mat()
        det.detect(m, out)
        val faces = ArrayList<Face>()
        val row = FloatArray(15)
        for (i in 0 until out.rows()) {
            out.get(i, 0, row)
            faces.add(Face(row[0], row[1], row[2], row[3], row[14], row.copyOfRange(4, 14)))
        }
        m.release(); out.release()
        return faces
    }

    override fun faceFeature(img: Rgb, face: Face): FloatArray? = synchronized(lock) {
        val rec = recognizer ?: return null
        if (face.landmarks.size != 10) return null
        val m = bgr(img)
        val row = Mat(1, 15, CvType.CV_32F)
        row.put(0, 0, floatArrayOf(face.x, face.y, face.w, face.h) + face.landmarks + floatArrayOf(face.score))
        val aligned = Mat()
        rec.alignCrop(m, row, aligned)
        val feat = Mat()
        rec.feature(aligned, feat)
        val v = FloatArray(feat.total().toInt())
        feat.get(IntArray(feat.dims()), v)
        m.release(); row.release(); aligned.release(); feat.release()
        return ImageOps.l2normalize(v)
    }
}
