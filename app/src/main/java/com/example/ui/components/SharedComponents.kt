package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.engine.RuntimePhase
import com.example.engine.RuntimeStatus
import com.example.ui.theme.MonoFontFamily

@Composable
fun StatusPill(
  text: String,
  containerColor: Color,
  contentColor: Color,
  modifier: Modifier = Modifier,
  showDot: Boolean = false,
  pulse: Boolean = false,
) {
  val dotAlpha = if (pulse) {
    val transition = rememberInfiniteTransition(label = "status_pulse")
    val animated by transition.animateFloat(
      initialValue = 0.35f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
      label = "pulse_alpha",
    )
    animated
  } else {
    1f
  }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(999.dp),
    color = containerColor,
    border = BorderStroke(1.dp, contentColor.copy(alpha = 0.25f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (showDot) {
        Box(
          modifier = Modifier
            .size(7.dp)
            .alpha(dotAlpha)
            .clip(CircleShape)
            .background(contentColor),
        )
      }
      Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun RuntimeStatusBadge(
  status: RuntimeStatus,
  modifier: Modifier = Modifier,
) {
  val bg by animateColorAsState(
    targetValue = when (status.phase) {
      RuntimePhase.READY -> MaterialTheme.colorScheme.tertiaryContainer
      RuntimePhase.GENERATING -> MaterialTheme.colorScheme.primaryContainer
      RuntimePhase.LOADING -> MaterialTheme.colorScheme.secondaryContainer
      RuntimePhase.ERROR -> MaterialTheme.colorScheme.errorContainer
      RuntimePhase.UNLOADED -> MaterialTheme.colorScheme.surfaceContainerHigh
    },
    label = "runtime_bg",
  )
  val fg by animateColorAsState(
    targetValue = when (status.phase) {
      RuntimePhase.READY -> MaterialTheme.colorScheme.onTertiaryContainer
      RuntimePhase.GENERATING -> MaterialTheme.colorScheme.onPrimaryContainer
      RuntimePhase.LOADING -> MaterialTheme.colorScheme.onSecondaryContainer
      RuntimePhase.ERROR -> MaterialTheme.colorScheme.onErrorContainer
      RuntimePhase.UNLOADED -> MaterialTheme.colorScheme.onSurfaceVariant
    },
    label = "runtime_fg",
  )
  val label = when (status.phase) {
    RuntimePhase.READY -> "${status.backend} READY"
    RuntimePhase.GENERATING -> "${status.backend} RUNNING"
    RuntimePhase.LOADING -> "LOADING…"
    RuntimePhase.ERROR -> "ENGINE ERROR"
    RuntimePhase.UNLOADED -> "NO MODEL"
  }

  StatusPill(
    text = label,
    containerColor = bg,
    contentColor = fg,
    modifier = modifier,
    showDot = true,
    pulse = status.phase == RuntimePhase.GENERATING || status.phase == RuntimePhase.LOADING,
  )
}

@Composable
fun CodeBlockCard(
  title: String,
  code: String,
  modifier: Modifier = Modifier,
  accentColor: Color = MaterialTheme.colorScheme.secondary,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerLowest)
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
      .padding(10.dp),
  ) {
    Text(
      text = title.uppercase(),
      style = MaterialTheme.typography.labelSmall,
      color = accentColor,
      fontWeight = FontWeight.SemiBold,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = code,
      style = MaterialTheme.typography.bodySmall.copy(
        fontFamily = MonoFontFamily,
        color = MaterialTheme.colorScheme.onSurface,
      ),
    )
  }
}

@Composable
fun BundledArtwork(
  resId: Int,
  contentDescription: String,
  modifier: Modifier = Modifier,
  contentScale: ContentScale = ContentScale.Crop,
) {
  val previewPainter = if (LocalInspectionMode.current) painterResource(resId) else null
  AsyncImage(
    model = resId,
    contentDescription = contentDescription,
    placeholder = previewPainter,
    error = previewPainter,
    contentScale = contentScale,
    modifier = modifier,
  )
}

@Composable
fun SectionHeader(
  title: String,
  subtitle: String? = null,
  trailing: @Composable (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      if (!subtitle.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (trailing != null) {
      Spacer(modifier = Modifier.width(8.dp))
      trailing()
    }
  }
}
