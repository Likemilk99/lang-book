package app.lectura.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectura.LecturaApp
import app.lectura.R
import app.lectura.data.CrashReports
import app.lectura.images.ImageHit
import app.lectura.images.PixabayApi
import app.lectura.images.WordImageRepository
import app.lectura.images.WordImageState
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * Картинка к слову (пиктограмма ARASAAC или фото Pixabay, скачана на устройство). Пока ищется — серый
 * прямоугольник, если нет — нейтральная заглушка; карточка работает в любом случае. Долгое нажатие —
 * «Другая картинка» / «Убрать картинку». Подпись с источником и автором открывает страницу картинки
 * (атрибуция по правилам Pixabay и лицензии ARASAAC CC BY-NC-SA).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WordImageView(word: String, translation: String?, modifier: Modifier = Modifier, height: Dp = 150.dp) {
    val repo = LecturaApp.instance.wordImages
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    SideEffect { CrashReports.note("word picture: $word") }
    val state by remember(word) { repo.image(word, translation) }
        .collectAsStateWithLifecycle(initialValue = WordImageState.Loading)
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    if (state is WordImageState.Hidden) return

    val shape = RoundedCornerShape(12.dp)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(height).clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .combinedClickable(onClick = {}, onLongClick = { menu = true }),
            contentAlignment = Alignment.Center,
        ) {
            when (val s = state) {
                // Пиктограмма квадратная, на прозрачном фоне: целиком, на белом (и в тёмной теме). Фото — обрезаем.
                is WordImageState.Ready -> if (s.source == ImageHit.ARASAAC) AsyncImage(
                    model = s.file,
                    contentDescription = word,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(height).background(Color.White).padding(8.dp),
                ) else AsyncImage(
                    model = s.file,
                    contentDescription = word,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(height),
                )
                is WordImageState.Error -> Placeholder(errorText(s.message))
                WordImageState.NotFound -> Placeholder(null)
                else -> Unit // Loading: просто серый фон
            }
            if (busy) Text("…", style = MaterialTheme.typography.titleLarge)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.image_another)) }, onClick = {
                    menu = false
                    busy = true
                    scope.launch {
                        repo.next(word, translation)
                        busy = false
                    }
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.image_remove)) }, onClick = {
                    menu = false
                    scope.launch { repo.disable(word) }
                })
            }
        }
        (state as? WordImageState.Ready)?.let { s ->
            val author = s.author?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
            val label = if (s.source == ImageHit.ARASAAC) "ARASAAC$author · CC BY-NC-SA" else "Pixabay$author"
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 2.dp).clickable(enabled = !s.pageUrl.isNullOrBlank()) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.pageUrl))) }
                },
            )
        }
    }
}

/** [WordImageState.Error] carries a technical message; show it in the interface language. */
@Composable
private fun errorText(message: String): String = when {
    message == WordImageRepository.OFFLINE -> stringResource(R.string.image_offline)
    message == PixabayApi.NO_KEY -> stringResource(R.string.image_no_key)
    message.startsWith(PixabayApi.BAD_KEY) -> stringResource(R.string.image_bad_key, message.removePrefix(PixabayApi.BAD_KEY).trim())
    else -> stringResource(R.string.image_failed)
}

@Composable
private fun Placeholder(message: String?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
        Icon(Icons.Outlined.Image, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(36.dp))
        if (message != null) Text(
            message,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
            textAlign = TextAlign.Center,
        )
    }
}
