package com.braviafamily.tv.ui

import android.content.*
import android.content.pm.*
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.braviafamily.tv.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ApplicationTile(val component: ComponentName, val name: String, val activity: ActivityInfo)
private data class Icon(val bitmap: Bitmap, val banner: Boolean)

private fun loadApps(pm: PackageManager) =
    listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap { category ->
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
    }.distinctBy { it.activityInfo.packageName }.map {
        val info = it.activityInfo
        ApplicationTile(ComponentName(info.packageName, info.name), it.loadLabel(pm).toString(), info)
    }.sortedBy { it.name }

@Composable fun AppsScreen(context: Context, launch: (Intent) -> Unit, back: () -> Unit) {
    val pm = context.packageManager
    val apps by produceState(emptyList<ApplicationTile>(), pm) {
        value = withContext(Dispatchers.IO) { loadApps(pm) }
    }
    val cache = remember {
        object : LruCache<ComponentName, Icon>(4 * 1024 * 1024) {
            override fun sizeOf(key: ComponentName, value: Icon) = value.bitmap.allocationByteCount
        }
    }
    val obsidian = remember { Brush.verticalGradient(listOf(Color(0xff1d212d), Color(0xff11141d))) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(78.dp).padding(horizontal = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("全部应用", type = Type.Page)
            Label("${apps.size} 个", type = Type.Meta, modifier = Modifier.weight(1f))
            Pill("返回设置", icon = Symbol.Left, initial = true, click = back)
        }
        LazyVerticalGrid(GridCells.Fixed(4), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            itemsIndexed(apps, key = { _, app -> app.component.flattenToString() }) { i, tile ->
                val icon by produceState(cache.get(tile.component), tile) {
                    if (value == null) value = withContext(Dispatchers.IO) {
                        val banner = runCatching { tile.activity.loadBanner(pm)?.toBitmap(400, 225) }.getOrNull()
                        val result = if (banner != null) Icon(banner, true) else runCatching {
                            Icon(tile.activity.loadIcon(pm).toBitmap(112, 112), false)
                        }.getOrNull()
                        result?.also { cache.put(tile.component, it) }
                    }
                }
                TitledCard(tile.name, { launch(Intent.makeMainActivity(tile.component)) },
                    Modifier.fillMaxWidth().rowEdges(i, apps.size, 4)) {
                    Box(Modifier.matchParentSize().background(obsidian), contentAlignment = Alignment.Center) {
                        val current = icon
                        when {
                            current == null -> Glyph(Symbol.Grid, 42.dp, tint = TextSecondary)
                            current.banner -> {
                                Image(current.bitmap.asImageBitmap(), tile.name, Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop)
                                Box(Modifier.matchParentSize().background(Color.Black.copy(.06f)))
                            }
                            else -> Image(current.bitmap.asImageBitmap(), tile.name,
                                Modifier.size(56.dp).softShadow(13.dp, 10.dp).clip(RoundedCornerShape(13.dp)),
                                contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
    }
}
