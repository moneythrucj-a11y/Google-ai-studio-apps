package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.AgentPlan
import com.example.engine.PlanStepStatus
import com.example.ui.theme.MonoFontFamily
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

data class AgentAttachedImage(
  val id: String,
  val uri: Uri,
  val bitmap: Bitmap,
)

/**
 * Safely decodes and downsamples a Photo Picker image URI so it stays well under
 * memory budgets and Gemini's 20MB inline request limit.
 */
fun decodeSampledBitmap(
  context: Context,
  uri: Uri,
  maxDimension: Int = 1280,
): Bitmap? = runCatching {
  val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  context.contentResolver.openInputStream(uri)?.use { stream ->
    BitmapFactory.decodeStream(stream, null, boundsOpts)
  }
  val width = boundsOpts.outWidth
  val height = boundsOpts.outHeight
  if (width <= 0 || height <= 0) return@runCatching null

  var inSampleSize = 1
  while (max(width / inSampleSize, height / inSampleSize) > maxDimension * 2) {
    inSampleSize *= 2
  }
  val decodeOpts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
  val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
    BitmapFactory.decodeStream(stream, null, decodeOpts)
  } ?: return@runCatching null

  val maxSide = max(raw.width, raw.height)
  if (maxSide <= maxDimension) {
    raw
  } else {
    val scale = maxDimension.toFloat() / maxSide.toFloat()
    val targetW = (raw.width * scale).roundToInt().coerceAtLeast(1)
    val targetH = (raw.height * scale).roundToInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(raw, targetW, targetH, true)
    if (scaled !== raw) raw.recycle()
    scaled
  }
}.getOrNull()

@Stable
class AgentTtsController(private val context: Context) {
  var isReady by mutableStateOf(false)
    private set
  var speakingMessageId by mutableStateOf<String?>(null)
    private set

  private var tts: TextToSpeech? = null

  init {
    tts = TextToSpeech(context.applicationContext) { status ->
      if (status == TextToSpeech.SUCCESS) {
        tts?.language = Locale.getDefault()
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
          override fun onStart(utteranceId: String?) {
            speakingMessageId = utteranceId
          }

          override fun onDone(utteranceId: String?) {
            if (speakingMessageId == utteranceId) {
              speakingMessageId = null
            }
          }

          @Deprecated("Deprecated in Java")
          override fun onError(utteranceId: String?) {
            if (speakingMessageId == utteranceId) {
              speakingMessageId = null
            }
          }
        })
        isReady = true
      }
    }
  }

  fun speak(messageId: String, text: String) {
    if (!isReady) return
    if (speakingMessageId == messageId) {
      stop()
      return
    }
    val clean = text.replace(Regex("""[*_`#>\[\]]"""), " ").trim().take(3800)
    if (clean.isBlank()) return
    speakingMessageId = messageId
    tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, messageId)
  }

  fun stop() {
    tts?.stop()
    speakingMessageId = null
  }

  fun shutdown() {
    tts?.stop()
    tts?.shutdown()
    tts = null
    speakingMessageId = null
    isReady = false
  }
}

@Composable
fun rememberAgentTtsController(): AgentTtsController {
  val context = LocalContext.current
  val controller = remember { AgentTtsController(context) }
  DisposableEffect(controller) {
    onDispose { controller.shutdown() }
  }
  return controller
}

@Composable
fun AttachedImagesStrip(
  images: List<AgentAttachedImage>,
  onRemove: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (images.isEmpty()) return
  LazyRow(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    contentPadding = PaddingValues(end = 4.dp),
  ) {
    items(images, key = { it.id }) { item ->
      val imgBitmap = remember(item.id) { item.bitmap.asImageBitmap() }
      Box(
        modifier = Modifier
          .size(72.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHigh),
      ) {
        Image(
          bitmap = imgBitmap,
          contentDescription = stringResource(R.string.cd_attached_image),
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        IconButton(
          onClick = { onRemove(item.id) },
          modifier = Modifier
            .align(Alignment.TopEnd),
        ) {
          Box(
            modifier = Modifier
              .size(22.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = stringResource(R.string.cd_remove_image),
              tint = MaterialTheme.colorScheme.surface,
              modifier = Modifier.size(14.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
fun ExecutionPlanCard(
  plan: AgentPlan?,
  planError: String?,
  isPlanning: Boolean,
  modifier: Modifier = Modifier,
) {
  if (plan == null && planError == null && !isPlanning) return
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(
      1.dp,
      if (planError != null && plan == null) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
      } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
      },
    ),
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(spring()),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.AccountTree,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = if (isPlanning && plan == null) "Generating Execution Plan..." else "Execution Plan",
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      if (planError != null && plan == null) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Plan skipped: $planError",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (plan != null) {
        if (plan.summary.isNotBlank()) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = plan.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        plan.steps.forEach { step ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            when (step.status) {
              PlanStepStatus.RUNNING -> CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
              )
              PlanStepStatus.DONE -> Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Step done",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(15.dp),
              )
              PlanStepStatus.ERROR -> Icon(
                imageVector = Icons.Default.Error,
                contentDescription = "Step error",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(15.dp),
              )
              PlanStepStatus.PENDING -> Icon(
                imageVector = Icons.Default.RadioButtonUnchecked,
                contentDescription = "Step pending",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "${step.index}. ${step.title}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
            if (step.toolHint.isNotBlank()) {
              Spacer(modifier = Modifier.width(6.dp))
              Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
              ) {
                Text(
                  text = step.toolHint,
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                  color = MaterialTheme.colorScheme.secondary,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}
