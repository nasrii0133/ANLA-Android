package com.nasrii0133.anla.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nasrii0133.anla.telemetry.AnlaTelemetry
import com.nasrii0133.anla.telemetry.AnlaTelemetryEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Birleşik cihaz-içi ML Kit OCR motoru (Latin + Japonca gömülü modeller).
 *
 * - Kamera, galeri, dosya seçici görselleri ve taranmış/karma PDF sayfaları aynı motoru kullanır.
 * - EXIF yönlendirme bilgisi (portrait/landscape/90/180/270) ve yüksek çözünürlüklü kamera
 *   fotoğraflarında güvenli örnekleme ile bellek taşmasını (OOM) önler.
 * - Varsayılan olarak bellek-güvenli SIRALI (sequential) çift tanıma uygular: aynı `InputImage`
 *   örneğinin iki native ML Kit TFLite iş hattında eşzamanlı paylaşılmasından doğabilecek
 *   native bellek sıçramasını ve iptal anındaki `Bitmap.recycle()` yarış riskini önler.
 * - Ham OCR metni hiçbir koşulda loglanmaz.
 */
class MultiScriptOcrEngine(
    private val latinRecognizerFactory: () -> TextRecognizer = {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    },
    private val japaneseRecognizerFactory: () -> TextRecognizer = {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    },
    private val allowConcurrentDualExecution: Boolean = false
) {

    suspend fun recognizeFromUri(
        context: Context,
        uri: Uri
    ): OcrScriptSelectionResult = withContext(Dispatchers.IO) {
        val loaded = loadBoundedImageWithExif(context, uri)
        try {
            val inputImage = loaded?.let { (bitmap, rotationDegrees) ->
                InputImage.fromBitmap(bitmap, rotationDegrees)
            } ?: InputImage.fromFilePath(context, uri)

            recognizeInputImage(inputImage)
        } finally {
            loaded?.first?.recycle()
        }
    }

    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        rotationDegrees: Int = 0
    ): OcrScriptSelectionResult {
        return recognizeInputImage(InputImage.fromBitmap(bitmap, rotationDegrees))
    }

    suspend fun recognizeInputImage(
        image: InputImage
    ): OcrScriptSelectionResult {
        val startMs = System.currentTimeMillis()
        var latinRecognizer: TextRecognizer? = null
        var japaneseRecognizer: TextRecognizer? = null

        return try {
            val (latinOutcome, japaneseOutcome) = if (allowConcurrentDualExecution) {
                coroutineScope {
                    val latinDeferred = async {
                        try {
                            val recognizer = latinRecognizerFactory()
                            latinRecognizer = recognizer
                            awaitRecognition(recognizer, image) to null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null to e
                        }
                    }
                    val japaneseDeferred = async {
                        try {
                            val recognizer = japaneseRecognizerFactory()
                            japaneseRecognizer = recognizer
                            awaitRecognition(recognizer, image) to null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null to e
                        }
                    }
                    latinDeferred.await() to japaneseDeferred.await()
                }
            } else {
                val latinRes = try {
                    val recognizer = latinRecognizerFactory()
                    latinRecognizer = recognizer
                    awaitRecognition(recognizer, image) to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to e
                }
                val japaneseRes = try {
                    val recognizer = japaneseRecognizerFactory()
                    japaneseRecognizer = recognizer
                    awaitRecognition(recognizer, image) to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to e
                }
                latinRes to japaneseRes
            }

            val (latinText, latinError) = latinOutcome
            val (japaneseText, japaneseError) = japaneseOutcome

            if (latinText == null && japaneseText == null) {
                throw (japaneseError ?: latinError ?: IllegalStateException("OCR tanıyıcı başlatılamadı."))
            }

            val selection = OcrScriptRouter.selectBestResult(
                latinRawText = latinText,
                japaneseRawText = japaneseText
            )
            AnlaTelemetry.record(
                event = AnlaTelemetryEvent.OCR_COMPLETED,
                params = mapOf(
                    "selectedScript" to selection.selectedScript.name,
                    "durationMs" to (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                )
            )
            selection
        } finally {
            closeSafely(latinRecognizer)
            closeSafely(japaneseRecognizer)
        }
    }

    /**
     * Çok sayfalı taranmış PDF belgelerinde her sayfa için tanıyıcıyı yeniden oluşturmamak adına
     * açık oturumla çoklu sayfa taraması sunar.
     */
    fun openSession(): MultiScriptOcrSession = MultiScriptOcrSession(
        latinRecognizerFactory = latinRecognizerFactory,
        japaneseRecognizerFactory = japaneseRecognizerFactory,
        allowConcurrentDualExecution = allowConcurrentDualExecution
    )

    private fun loadBoundedImageWithExif(
        context: Context,
        uri: Uri
    ): Pair<Bitmap, Int>? {
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            } ?: return null

            val rawWidth = boundsOptions.outWidth
            val rawHeight = boundsOptions.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) return null

            val rotationDegrees = readExifRotationDegrees(context, uri)
            val sampleSize = OcrImageExifHelper.computeInSampleSize(
                width = rawWidth,
                height = rawHeight,
                maxDimensionPx = OcrImageExifHelper.MAX_SAFE_OCR_DIMENSION_PX
            )

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return null

            bitmap to rotationDegrees
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun readExifRotationDegrees(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
                OcrImageExifHelper.exifOrientationToRotationDegrees(orientation)
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    companion object {
        internal suspend fun awaitRecognition(
            recognizer: TextRecognizer,
            image: InputImage
        ): String = suspendCancellableCoroutine { continuation ->
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    if (continuation.isActive) {
                        continuation.resume(visionText.text)
                    }
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) {
                        continuation.resumeWithException(error)
                    }
                }
                .addOnCanceledListener {
                    if (continuation.isActive) {
                        continuation.cancel()
                    }
                }
        }

        internal fun closeSafely(recognizer: TextRecognizer?) {
            try {
                recognizer?.close()
            } catch (_: Exception) {
                // Kapatma hatasını yut.
            }
        }
    }
}

class MultiScriptOcrSession internal constructor(
    latinRecognizerFactory: () -> TextRecognizer,
    japaneseRecognizerFactory: () -> TextRecognizer,
    private val allowConcurrentDualExecution: Boolean = false
) : AutoCloseable {

    private val latinRecognizer: TextRecognizer? = try {
        latinRecognizerFactory()
    } catch (_: Exception) {
        null
    }

    private val japaneseRecognizer: TextRecognizer? = try {
        japaneseRecognizerFactory()
    } catch (_: Exception) {
        null
    }

    suspend fun recognize(image: InputImage): OcrScriptSelectionResult {
        val (latinOutcome, japaneseOutcome) = if (allowConcurrentDualExecution) {
            coroutineScope {
                val latinDeferred = async {
                    if (latinRecognizer != null) {
                        try {
                            MultiScriptOcrEngine.awaitRecognition(latinRecognizer, image) to null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null to e
                        }
                    } else {
                        null to null
                    }
                }
                val japaneseDeferred = async {
                    if (japaneseRecognizer != null) {
                        try {
                            MultiScriptOcrEngine.awaitRecognition(japaneseRecognizer, image) to null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null to e
                        }
                    } else {
                        null to null
                    }
                }
                latinDeferred.await() to japaneseDeferred.await()
            }
        } else {
            val latinRes = if (latinRecognizer != null) {
                try {
                    MultiScriptOcrEngine.awaitRecognition(latinRecognizer, image) to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to e
                }
            } else {
                null to null
            }
            val japaneseRes = if (japaneseRecognizer != null) {
                try {
                    MultiScriptOcrEngine.awaitRecognition(japaneseRecognizer, image) to null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to e
                }
            } else {
                null to null
            }
            latinRes to japaneseRes
        }

        val (latinText, latinError) = latinOutcome
        val (japaneseText, japaneseError) = japaneseOutcome

        if (latinText == null && japaneseText == null) {
            throw (japaneseError ?: latinError ?: IllegalStateException("OCR tanıyıcı başlatılamadı."))
        }

        return OcrScriptRouter.selectBestResult(
            latinRawText = latinText,
            japaneseRawText = japaneseText
        )
    }

    override fun close() {
        MultiScriptOcrEngine.closeSafely(latinRecognizer)
        MultiScriptOcrEngine.closeSafely(japaneseRecognizer)
    }
}
