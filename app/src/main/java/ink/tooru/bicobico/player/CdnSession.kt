package ink.tooru.bicobico.player

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import ink.tooru.bicobico.data.Diagnostics
import ink.tooru.bicobico.data.Metric
import ink.tooru.bicobico.data.Stream

private val audioHistory = CdnHistory()
private val videoHistory = CdnHistory()

internal class CdnSession(context: Context, stream: Stream, routes: StreamRoutes, preference: Int, session: Long) {
    private val network = runCatching {
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork?.networkHandle
    }.getOrNull() ?: 0L

    private fun track(urls: List<String>, route: TrackRoutes, audio: Boolean, bitrate: Int, mode: Int, session: Long) =
        CdnTrack(urls,route,audio,bitrate,mode,network,if (audio) audioHistory else videoHistory) { why,from,to,bps,buffer ->
            Diagnostics.measure(Metric.CDN,session,if (audio) 1L else 0L,why.code,from.toLong(),to.toLong(),bps,buffer)
            if (why != RouteReason.SAMPLE)
                Log.i("BiCoBiCo","CDN audio=$audio reason=$why from=$from to=$to bps=$bps bufferedMs=$buffer")
        }

    private fun routed(urls: List<String>, route: TrackRoutes, audio: Boolean, bitrate: Int, line: Int, session: Long): CdnTrack {
        val candidates = mediaCandidates(urls,line)
        val mode = if (Mirror.find(line) != null && compatibleHost(candidates.first()) == null) CDN_AUTO else line
        return track(candidates,route,audio,bitrate,mode,session)
    }

    val video = routed(listOf(stream.url) + stream.videoBackup,routes.video,false,stream.bitrate,preference,session)
    // Numeric backup indices are video-only. A provider preference applies to each track independently.
    val audio = stream.audio?.let {
        routed(listOf(it) + stream.audioBackup,routes.audio,true,stream.audioBitrate,
            if (preference > 0) CDN_AUTO else preference,session)
    }

    fun update(player: ExoPlayer, waiting: Long?) {
        val health = BufferHealth(player.playWhenReady,player.totalBufferedDuration,waiting,player.playbackParameters.speed)
        video.health = health
        audio?.health = health
        player.videoFormat?.bitrate?.takeIf { it > 0 }?.let { video.bitrate = it }
        player.audioFormat?.bitrate?.takeIf { it > 0 }?.let { audio?.bitrate = it }
    }
}
