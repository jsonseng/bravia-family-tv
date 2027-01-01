@file:Suppress("UNUSED_PARAMETER")
package com.braviafamily.tv.player

import androidx.media3.common.Player
import com.braviafamily.tv.data.db.Entry
import okhttp3.Request
import okhttp3.Response

// R8 can discard all guarded telemetry calls and their event strings.
internal fun monitorPlayback(player: Player, video: Entry): ((String, Long) -> Unit)? = null
internal fun reportTransfer(request: Request, response: Response) = Unit
