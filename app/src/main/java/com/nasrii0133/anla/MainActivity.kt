
package com.nasrii0133.anla

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nasrii0133.anla.ui.theme.ANLATheme

private val Navy = Color(0xFF172B4D)
private val Teal = Color(0xFF16A6A1)
private val Background = Color(0xFFF5F8FA)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ANLATheme {
                ANLAHomeScreen()
            }
        }
    }
}

@Composable
fun ANLAHomeScreen() {
    val context = LocalContext.current

    var recognizedText by remember { mutableStateOf("") }
    var summaryText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            status = "Belge inceleniyor..."
            recognizedText = ""
            summaryText = ""

            try {
                val image = InputImage.fromFilePath(context, uri)
                val recognizer = TextRecognition.getClient(
                    TextRecognizerOptions.DEFAULT_OPTIONS
                )

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        recognizedText = visionText.text

                        status = if (visionText.text.isBlank()) {
                            "Görselde okunabilir bir yazı bulunamadı."
                        } else {
                            "Belgedeki yazılar başarıyla çıkarıldı."
                        }

                        recognizer.close()
                    }
                    .addOnFailureListener {
                        status = "Belge okunurken bir hata oluştu."
                        recognizer.close()
                    }

            } catch (e: Exception) {
                status = "Görsel açılamadı: ${e.localizedMessage}"
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "ANLA",
                fontSize = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Navy,
                letterSpacing = 5.sp
            )

            Text(
                text = "Karmaşık belgeleri kolayca anla.",
                fontSize = 15.sp,
                color = Color.Gray,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(55.dp))

            Box(
                modifier = Modifier
                    .size(125.dp)
                    .background(
                        color = Color(0xFFDDF3F1),
                        shape = RoundedCornerShape(32.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "▤",
                    fontSize = 65.sp,
                    color = Teal
                )
            }

            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "Belgelerini bizimle keşfet",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = Navy
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Metinleri tara, sade açıklamalarını gör ve önemli noktaları kolayca öğren.",
                fontSize = 14.sp,
                color = Color.Gray,
                textAlign = TextAlign.Center,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(35.dp))

            Button(
                onClick = { imagePicker.launch("image/*") },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Teal
                )
            ) {
                Text(
                    text = "Belge Tara",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = { imagePicker.launch("image/*") },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = "Galeriden Seç",
                    fontSize = 16.sp,
                    color = Navy
                )
            }

            if (status.isNotEmpty()) {
                Spacer(modifier = Modifier.height(25.dp))

                Text(
                    text = status,
                    color = Teal,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            if (recognizedText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color.White
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Belgeden Çıkarılan Metin",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Navy
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = recognizedText,
                            fontSize = 14.sp,
                            color = Color.DarkGray,
                            lineHeight = 21.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        summaryText = createQuickSummary(recognizedText)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Navy
                    )
                ) {
                    Text(
                        text = "Hızlı Özet Oluştur",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (summaryText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFFDDF3F1)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Belgenin Hızlı Özeti",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Navy
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = summaryText,
                            fontSize = 14.sp,
                            color = Color.DarkGray,
                            lineHeight = 21.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "ANLA • Belgelerini anlamanın kolay yolu",
                fontSize = 11.sp,
                color = Color.Gray
            )
        }
    }
}

private fun createQuickSummary(text: String): String {
    val sentences = text
        .replace("\n", " ")
        .split(Regex("(?<=[.!?])\\s+"))
        .map { it.trim() }
        .filter { it.length > 20 }

    return if (sentences.isEmpty()) {
        "Özet oluşturulamadı."
    } else {
        sentences.take(3).joinToString("\n\n")
    }
}
