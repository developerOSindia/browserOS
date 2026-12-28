package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R

private data class HelpTopic(
    val icon: Int,
    val color: androidx.compose.ui.graphics.Color,
    val title: String,
    val body: String
)

@Composable
fun HelpCenterComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onReplayOnboarding: () -> Unit
) {
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en

    val topics = listOf(
        HelpTopic(
            R.drawable.assistant,
            BrandPalette.Orange,
            t("1. Run AI on Your Phone (Qwen / Llama)", "1. फ़ोन पर AI चलाएँ"),
            t(
                "Open Local AI Models, download a lightweight GGUF like Qwen2.5 0.5B in the background, then tap Use Model. Chat works completely offline — no Termux or server required.",
                "लोकल AI मॉडल खोलें, Qwen2.5 0.5B बैकग्राउंड में डाउनलोड करें और 'उपयोग करें' दबाएँ। पूरी तरह ऑफ़लाइन।"
            )
        ),
        HelpTopic(
            R.drawable.lock,
            BrandPalette.Cyan,
            t("2. Connect Your Own AI Key", "2. अपनी AI कुंजी जोड़ें"),
            t(
                "In AI Chat, tap the provider pill to pick Grok, Gemini, OpenAI, Claude, Groq, OpenRouter, Cloudflare, Ollama, or LM Studio. Keys stay encrypted with Android Keystore and are never saved in Private Mode.",
                "AI चैट में Grok, Gemini, OpenAI, Claude, Groq, OpenRouter, Ollama या LM Studio चुनें।"
            )
        ),
        HelpTopic(
            R.drawable.shield,
            BrandPalette.Emerald,
            t("3. Zero History, Ad & Popup Blocking", "3. ज़ीरो हिस्ट्री, विज्ञापन व पॉपअप सुरक्षा"),
            t(
                "HaGeZi Multi LIGHT (100,899+ domains), popup & redirect protection, tracking-parameter stripping, and No History Tracking are ON by default. Tap the padlock next to any URL for per-site JavaScript and Shield toggles.",
                "HaGeZi, पॉपअप रोकथाम और ज़ीरो हिस्ट्री डिफ़ॉल्ट चालू हैं। किसी भी साइट के लिए पैडलॉक दबाकर JS/शील्ड बदलें।"
            )
        ),
        HelpTopic(
            R.drawable.play,
            BrandPalette.Red,
            t("4. UC-Style Video Player & Fast Downloads", "4. वीडियो प्लेयर व तेज़ डाउनलोड"),
            t(
                "Tap ▶ Player over web videos for swipe brightness/volume, double-tap ±10s, hold for 2× speed, A–B loop, sleep timer, auto-rotate, background audio, and .srt/.vtt subtitles. Save videos offline with 6 parallel threads.",
                "▶ प्लेयर दबाएँ — जेस्चर, गति, A–B लूप, स्लीप टाइमर, ऑटो-रोटेट, बैकग्राउंड ऑडियो और 6-थ्रेड डाउनलोड।"
            )
        ),
        HelpTopic(
            R.drawable.search,
            BrandPalette.Cyan,
            t("5. Smart Browsing Tools", "5. स्मार्ट ब्राउज़िंग टूल्स"),
            t(
                "Highlight text to Ask AI or Search Web. Use Find in Page with match counts, Reader Mode with A-/A+, Bottom Address Bar for one-handed reach, and Custom HTTPS Search Engines in Settings.",
                "टेक्स्ट चुनकर AI से पूछें, पेज में खोजें, रीडर मोड, नीचे एड्रेस बार और कस्टम सर्च इंजन सेटिंग्स में।"
            )
        ),
        HelpTopic(
            R.drawable.private_mode,
            BrandPalette.Orange,
            t("6. Private Mode vs Spaces", "6. निजी मोड बनाम स्पेसेज़"),
            t(
                "Spaces organize workflows logically (Personal / Work / Study / Research). For isolated cookies, separate process, and screenshot blocking, open Private Mode.",
                "स्पेसेज़ तार्किक समूह हैं। पूर्ण अलगाव और स्क्रीनशॉट लॉक के लिए निजी मोड खोलें।"
            )
        )
    )

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Help & Getting Started", "सहायता व गाइड"),
                subtitle = t("Plain-language guide to browserOS", "browserOS की सरल मार्गदर्शिका"),
                onBack = onBack
            )

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(topics) { idx, topic ->
                    GlassCard(modifier = Modifier.appleAppear(idx)) {
                        Row(verticalAlignment = Alignment.Top) {
                            TintedIconBadge(topic.icon, topic.color, size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = topic.title,
                                    color = c.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = topic.body,
                                    color = c.textMuted,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp
                                )
                            }
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(6.dp))
                    GradientActionButton(
                        text = t("Replay Welcome Tour", "स्वागत गाइड फिर देखें"),
                        onClick = onReplayOnboarding,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
