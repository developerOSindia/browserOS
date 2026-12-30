package `in`.devos.browser.ui.compose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.ui.OnboardingScreen

private data class OnboardingStep(
    val icon: Int,
    val accent: Color,
    val title: String,
    val body: String
)

@Composable
fun OnboardingComposeScreen(
    hindi: Boolean,
    onDone: () -> Unit,
    onOpenModels: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en

    var step by remember { mutableIntStateOf(0) }
    val steps = listOf(
        OnboardingStep(
            R.drawable.globe,
            BrandPalette.Orange,
            t("Welcome to browserOS", "browserOS में स्वागत है"),
            t(
                "A fast, lightweight, privacy-first Android browser by developerOS.\n\nNo account, no subscription, and zero ads — built to keep you in control.",
                "developerOS का निःशुल्क, तेज़ और सुरक्षित Android ब्राउज़र।\n\nकोई खाता नहीं, कोई सदस्यता नहीं और कोई विज्ञापन नहीं।"
            )
        ),
        OnboardingStep(
            R.drawable.shield,
            BrandPalette.Emerald,
            t("Shields & Zero History", "विज्ञापन रोकथाम व ज़ीरो हिस्ट्री"),
            t(
                "HaGeZi 100,899+ filter domains, popup & redirect guards, clean tracking links, and Zero History Tracking enabled by default.",
                "100,899+ फ़िल्टर डोमेन, पॉपअप रोकथाम, ट्रैकिंग लिंक सफ़ाई और ज़ीरो हिस्ट्री डिफ़ॉल्ट चालू।"
            )
        ),
        OnboardingStep(
            R.drawable.play,
            BrandPalette.Red,
            t("Video Player & Fast Downloads", "वीडियो प्लेयर व तेज़ डाउनलोड"),
            t(
                "Tap ▶ Player over web videos for swipe gestures, auto-rotate, background audio, A–B loop, subtitles, and 6-thread offline saving.",
                "वेब वीडियो पर ▶ प्लेयर दबाएँ — जेस्चर, ऑटो-रोटेट, बैकग्राउंड ऑडियो, उपशीर्षक और 6-थ्रेड डाउनलोड।"
            )
        ),
        OnboardingStep(
            R.drawable.assistant,
            BrandPalette.Cyan,
            t("Plug & Play Offline AI", "प्लग एंड प्ले ऑफ़लाइन AI"),
            t(
                "Download Qwen2.5 0.5B directly onto your phone and chat offline in one tap, or bring your own API key (Grok, Gemini, OpenAI, Claude).",
                "फ़ोन पर Qwen2.5 0.5B डाउनलोड करके ऑफ़लाइन चैट करें, या अपनी API कुंजी जोड़ें।"
            )
        )
    )

    val current = steps[step]

    AmbientScaffold {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(t("STEP ${step + 1} / 4", "चरण ${step + 1} / 4"), current.accent)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    OnboardingScreen.markDone(ctx)
                    onDone()
                }) {
                    Text(t("Skip", "छोड़ें"), color = c.textMuted, fontSize = 14.sp)
                }
            }

            Spacer(Modifier.weight(1f))

            val reduceMotion = rememberReduceMotion()
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                    } else {
                        val forward = targetState >= initialState
                        val dir = if (forward) 1 else -1
                        (slideInHorizontally(tween(320)) { dir * it / 3 } + scaleIn(tween(320), initialScale = 0.94f) + fadeIn(tween(240))) togetherWith
                            (slideOutHorizontally(tween(260)) { -dir * it / 4 } + fadeOut(tween(180)))
                    }
                },
                label = "onboardStep"
            ) { idx ->
                val item = steps[idx]
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (idx == 0) {
                        Image(
                            painter = painterResource(R.drawable.browseros_icon),
                            contentDescription = "browserOS",
                            modifier = Modifier.size(86.dp)
                        )
                    } else {
                        TintedIconBadge(item.icon, item.accent, size = 86.dp)
                    }
                    Spacer(Modifier.height(28.dp))
                    Text(
                        text = item.title,
                        color = c.text,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = item.body,
                        color = c.textMuted,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                steps.indices.forEach { i ->
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(if (i == step) 26.dp else 8.dp)
                            .clip(CircleShape)
                            .background(if (i == step) current.accent else c.border)
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            if (step == steps.lastIndex) {
                OutlinedButton(
                    onClick = {
                        OnboardingScreen.markDone(ctx)
                        onOpenModels()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(t("Download Offline AI Model (Qwen)", "ऑफ़लाइन AI मॉडल डाउनलोड करें"), color = c.text, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(10.dp))
            }

            GradientActionButton(
                text = if (step < steps.lastIndex) t("Next  →", "आगे  →") else t("Start Browsing  →", "ब्राउज़िंग शुरू करें  →"),
                onClick = {
                    if (step < steps.lastIndex) {
                        step++
                    } else {
                        OnboardingScreen.markDone(ctx)
                        onDone()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
