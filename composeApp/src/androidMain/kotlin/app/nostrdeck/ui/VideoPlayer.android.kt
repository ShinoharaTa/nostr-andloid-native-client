package app.nostrdeck.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.nostrdeck.model.NetworkTier
import app.nostrdeck.theme.DeckColors
import coil3.compose.AsyncImage
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType

/**
 * [#138] 同時再生を1本に抑える調停役。新しいプレイヤーが再生を始めたら
 * 直前に再生していたものを一時停止する（音の混在とデコーダ/帯域の浪費を防ぐ）。
 */
internal object VideoPlaybackArbiter {
    private var current: ExoPlayer? = null
    fun onPlay(player: ExoPlayer) {
        if (current !== player) current?.pause()
        current = player
    }
    fun onRelease(player: ExoPlayer) {
        if (current === player) current = null
    }
}

/**
 * [#138] Android: Media3/ExoPlayer によるインライン動画プレイヤー。
 *  - 遅延ロード: 最初はポスター（1フレーム目）+▶のみ。
 *    タップして初めて ExoPlayer を生成・再生する（従来はフィードに現れた瞬間に全動画が prepare されていた）
 *  - カード右下にミュートトグル（既定ミュート・ワンタップで音出し）と全画面ボタンを常設
 *  - 同時再生は1本まで（新しく再生すると他は一時停止）
 * Composable 破棄時にプレイヤーを解放してリークを防ぐ。
 */
@Composable
actual fun VideoPlayer(url: String, posterUrl: String?, blurhash: String?, modifier: Modifier) {
    // [#141] 一度再生した動画は、画面外へ出て戻ってきても再生UIのまま復帰させる
    // （プールに実体が残っていれば "再生済み" とみなす）。従来はポスターに戻り、
    // 押し直し＋位置0からのやり直しになっていた。
    var activated by remember(url) { mutableStateOf(ExoPlayerPool.has(url)) }
    if (!activated) {
        VideoPoster(url, posterUrl, blurhash, onPlay = { activated = true }, modifier = modifier)
    } else {
        ActiveVideoPlayer(url, modifier)
    }
}

/**
 * 再生前のポスター。NIP-92 imeta のサムネ([posterUrl])があればそれを表示し、
 * 無ければ1フレーム目を MediaMetadataRetriever で取得する
 * （HTTP range で必要部分のみ読む。Coil の VideoFrameDecoder は動画全体を
 * ダウンロードしてしまうため使わない）。取得失敗時は黒地 + ▶ のまま。
 * [#1088] それでも動画 1 本で数 MB になることがあるので、取ったフレームは保存し、モバイル回線では取らない。
 */
@Composable
private fun VideoPoster(url: String, posterUrl: String?, blurhash: String?, onPlay: () -> Unit, modifier: Modifier) {
    // [#1088] 1 フレーム目は保存して使い回す（[VideoPosterCache]）。モバイル回線では取りに行かない
    // （保存済みのものだけ出す。無ければ blurhash か黒地に ▶）。
    val context = LocalContext.current.applicationContext
    val repo = LocalRepository.current
    val tier by (repo?.networkTierFlow()?.collectAsState() ?: remember { mutableStateOf(NetworkTier.UNMETERED) })
    val metered = tier == NetworkTier.METERED || tier == NetworkTier.CONSTRAINED
    var poster by remember(url) { mutableStateOf(VideoPosterCache.cached(url)) }
    if (posterUrl == null) {
        LaunchedEffect(url, metered) {
            if (poster == null) poster = VideoPosterCache.load(context, url, allowNetwork = !metered)
        }
    }
    // [#140] imeta の blurhash があれば、ポスター/フレーム取得までの黒地の代わりに敷く。
    val blurPainter = rememberBlurhashPainter(blurhash)
    Box(
        modifier.fillMaxWidth().aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(DeckRadius.Md)).background(Color.Black)
            .clickable(onClick = onPlay),
    ) {
        if (blurPainter != null && poster == null) {
            Image(
                painter = blurPainter, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        }
        if (posterUrl != null) {
            AsyncImage(
                model = ImageProxy.proxied(posterUrl, width = 720),   // imeta の表紙も、ほかの画像と同じくプロキシを通す
                contentDescription = "動画",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else poster?.let {
            Image(
                bitmap = it,
                contentDescription = "動画",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.align(Alignment.Center).size(52.dp).clip(CircleShape).background(Color(0xCC000000)),
            contentAlignment = Alignment.Center,
        ) { Text("▶", color = Color.White, fontSize = DeckType.Title) }
        Text(
            "動画",
            color = Color(0xCCFFFFFF), fontSize = DeckType.Label,
            modifier = Modifier.align(Alignment.BottomEnd).padding(DeckSpace.Sm)
                .clip(RoundedCornerShape(DeckRadius.Sm)).background(Color(0x66000000))
                .padding(horizontal = DeckSpace.Xs, vertical = 1.dp),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ActiveVideoPlayer(url: String, modifier: Modifier) {
    val context = LocalContext.current
    var fullscreen by remember(url) { mutableStateOf(false) }
    // [#141] プールから取得（あれば位置ごと再利用、無ければ新規）。
    val player = remember(url) {
        val fresh = !ExoPlayerPool.has(url)
        ExoPlayerPool.acquire(context, url).apply {
            // 新規取得のときだけ自動で再生を始める（＝ポスターをタップした操作に対する応答）。
            // 復帰時は一時停止のまま位置を見せる（無音で勝手に鳴り出さない）。
            if (fresh) {
                playWhenReady = true
                VideoPlaybackArbiter.onPlay(this)
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) VideoPlaybackArbiter.onPlay(this@apply)
                    }
                })
            }
        }
    }
    // [#1140] ミュートの表示は、プレイヤーの実際の状態から始める。プールから戻ったプレイヤーは前に選んだ音の状態の
    // ままなので、常に「ミュート」から始めると、音が出ているのにミュートの表示になる（音声フォーカスの扱いともずれる）。
    var muted by remember(url) { mutableStateOf(ExoPlayerPool.isMuted(player)) }
    DisposableEffect(url) {
        onDispose {
            // [#141] 解放せずプールへ返す（一時停止のみ。位置は保持）。
            // 実体の解放は LRU の追い出しか Activity 破棄時（ExoPlayerPool.releaseAll）。
            ExoPlayerPool.recycle(url)
        }
    }

    val toggleMute = {
        muted = !muted
        // [#1140] 音を出すときだけ音声フォーカスを扱う（ミュートの間は、ほかのアプリの音を止めない）。
        ExoPlayerPool.setMuted(player, muted)
    }

    Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(DeckRadius.Md))) {
        // 全画面中はインライン側から player を外す（1つの player を2つの View に繋がない）。
        if (!fullscreen) {
            PlayerSurface(player, fullscreen = false, onFullscreenChange = { fullscreen = it })
            // ミュートトグルだけは標準コントローラーに無いので常設。
            // 下部のシークバーと重ならないよう右上に置く。
            Box(Modifier.align(Alignment.TopEnd).padding(DeckSpace.Sm)) {
                MuteButton(muted, toggleMute)
            }
        }
    }

    if (fullscreen) {
        // 全画面はコントローラー標準の全画面ボタンから遷移し、システムバーを隠した
        // 没入表示にする（バーを避けないとシークバーが画面外にはみ出す）。
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val view = LocalView.current
            SideEffect {
                val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
                WindowCompat.setDecorFitsSystemWindows(window, false)
                val insets = WindowCompat.getInsetsController(window, view)
                insets.hide(WindowInsetsCompat.Type.systemBars())
                insets.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                PlayerSurface(player, fullscreen = true, onFullscreenChange = { fullscreen = it })
                Box(Modifier.align(Alignment.TopEnd).padding(DeckSpace.Md)) {
                    MuteButton(muted, toggleMute)
                }
            }
        }
    }
}

/**
 * Media3 標準コントローラー付きの再生ビュー。全画面の出入りもコントローラー内蔵の
 * 全画面ボタンに任せる（リスナーを設定するとボタンが表示される）。
 */
@OptIn(UnstableApi::class)
@Composable
private fun PlayerSurface(player: ExoPlayer, fullscreen: Boolean, onFullscreenChange: (Boolean) -> Unit) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = true
                setShutterBackgroundColor(android.graphics.Color.BLACK)
            }
        },
        update = {
            it.player = player
            it.setFullscreenButtonClickListener { isFullScreen -> onFullscreenChange(isFullScreen) }
            it.setFullscreenButtonState(fullscreen)
        },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun MuteButton(muted: Boolean, onToggle: () -> Unit) {
    OverlayButton(
        icon = if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
        label = if (muted) "ミュート解除" else "ミュート",
        onClick = onToggle,
    )
}

@Composable
private fun OverlayButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(Color(0x99000000)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = DeckColors.Text, modifier = Modifier.size(18.dp)) }
}
