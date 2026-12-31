@file:Suppress("UNUSED_PARAMETER")
package com.braviafamily.tv.player

import androidx.media3.common.Player
import com.braviafamily.tv.data.db.Entry
import okhttp3.Request
import okhttp3.Response

// R8 removes these no-op hooks. Only the debug variant implements test telemetry.
internal fun monitorPlayback(player: Player, video: Entry): (String, Long) -> Unit = { _, _ -> }
internal fun reportTransfer(request: Request, response: Response) = Unit
