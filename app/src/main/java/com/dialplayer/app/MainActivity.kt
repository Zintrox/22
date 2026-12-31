package com.dialplayer.app

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.os.*
import android.util.LruCache
import android.view.View
import android.widget.*
import com.dialplayer.app.library.*
import com.dialplayer.app.playback.MusicService
import com.dialplayer.app.ui.CoverCarouselView
import com.dialplayer.app.ui.MenuView
import com.dialplayer.app.ui.ReflectionView
import com.dialplayer.app.wheel.ClickWheelView
import com.dialplayer.app.wheel.ClickWheelView.Key
import java.util.concurrent.Executors

class MainActivity : Activity(), ClickWheelView.Listener {
    private class Item(val label: String, val art: String? = null, val song: Song? = null, val action: () -> Unit)
    private class Page(val title: String, val items: List<Item>, var selected: Int = 0) {
        val labels = items.map { it.label }
    }

    private var lib = Library()
    private val stack = ArrayList<Page>()
    private var service: MusicService? = null
    private var mode = PROGRESS
    private var ticks = 0
    private var shown: Song? = null
    private var slideIndex = 0
    private var albumIndex = 0
    private var watchStart = 0L
    private var watchTotal = 0L
    private val onTheGo = ArrayList<Song>()
    private val wheel by lazy { findViewById<ClickWheelView>(R.id.wheel) }
    private val ratings by lazy { getSharedPreferences("ratings", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val bitmaps = object : LruCache<String, Bitmap>(12) {
        override fun create(key: String): Bitmap? = BitmapFactory.decodeFile(key)
    }

    private val flipper by lazy { findViewById<ViewFlipper>(R.id.flipper) }
    private val menu by lazy { findViewById<MenuView>(R.id.menu) }
    private val heading by lazy { findViewById<TextView>(R.id.heading) }
    private val preview by lazy { findViewById<CoverCarouselView>(R.id.preview) }
    private val coverView by lazy { findViewById<ReflectionView>(R.id.cover) }
    private val bar by lazy { findViewById<ProgressBar>(R.id.bar) }

    private val nowPlaying get() = flipper.displayedChild == 1
    private val browsing get() = flipper.displayedChild == 2
    private val audio get() = getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as MusicService.LocalBinder).service
            service?.onChange = { refresh() }
            refresh()
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            text(R.id.battery, "${level * 100 / scale}%")
        }
    }

    private val hideVolume = Runnable { mode = PROGRESS; refresh() }

    private val ticker = object : Runnable {
        override fun run() {
            if (nowPlaying) updatePlaying() else if (ticks++ % 7 == 0) slide()
            if (flipper.displayedChild == 0 && stack.last().title == "Cronómetro")
                replace(stopwatch(stack.last().selected))
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        volumeControlStream = AudioManager.STREAM_MUSIC
        findViewById<ClickWheelView>(R.id.wheel).listener = this
        stack.add(home())
        render()
        bindService(Intent(this, MusicService::class.java), connection, Context.BIND_AUTO_CREATE)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED) scan()
        else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) scan()
        else heading.text = "Sin permiso"
    }

    private fun scan() {
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            val result = MusicScanner.scan(applicationContext) { done, total ->
                runOnUiThread { heading.text = "Leyendo $done/$total" }
            }
            runOnUiThread { lib = result; ticks = 0; render() }
        }
        executor.shutdown()
    }

    // --- Menús ---

    private fun home(): Page = Page("Dial",
        listOf(Item("Música") {
            open("Música", listOf(Item("Carrusel") { browse() }) + categories() +
                Item("Buscar") { stack.add(searchPage("", 2)); render() })
        }) + categories() + listOf(
            Item("Aleatorio") { play(lib.songs.shuffled(), 0) },
            Item("Cronómetro") { stack.add(stopwatch(1)); render() },
            Item("Ajustes") { stack.add(settings(0)); render() },
            Item("Ahora suena") { showScreen(1) }
        ))

    private fun categories(): List<Item> = listOf(
        Item("Listas") {
            open("Listas", listOf(Item("En marcha (${onTheGo.size})") {
                songs("En marcha", onTheGo.toList()) }) + lib.playlists.map { p -> Item(p.name) { songs(p.name, p.songs) } })
        },
        Item("Artistas") {
            open("Artistas", lib.artists.map { a ->
                Item(a.name, artOf(a.songs)) { albums(a.name, lib.albumsOf(a.songs)) }
            })
        },
        Item("Álbumes") { albums("Álbumes", lib.albums) },
        Item("Canciones") { songs("Canciones", lib.songs) },
        Item("Géneros") {
            open("Géneros", lib.genres.map { (name, list) ->
                Item(name, artOf(list)) { songs(name, list) }
            })
        }
    )

    private fun open(title: String, items: List<Item>) {
        stack.add(Page(title, items.ifEmpty { listOf(Item("Sin elementos") {}) }))
        render()
    }

    private fun songs(title: String, list: List<Song>) {
        open(title, list.mapIndexed { i, s -> Item(s.title, s.art, s) { play(list, i) } })
    }

    private fun albums(title: String, list: List<Album>) {
        open(title, list.map { a -> Item(a.name, artOf(a.songs)) { songs(a.name, a.songs) } })
    }

    private fun artOf(list: List<Song>): String? = list.firstNotNullOfOrNull { it.art }

    private fun play(list: List<Song>, index: Int) {
        val player = service ?: return
        if (list.isEmpty()) return
        player.play(list, index)
        showScreen(1)
    }

    // --- Funciones ---

    private fun replace(page: Page) {
        stack[stack.lastIndex] = page
        render()
    }

    private fun browse() {
        if (lib.albums.isNotEmpty()) showScreen(2)
    }

    private fun updateBrowser() {
        val album = lib.albums.getOrNull(albumIndex) ?: return
        findViewById<CoverCarouselView>(R.id.browser)
            .show(artOf(album.songs)?.let { bitmaps.get(it) })
        text(R.id.browserTitle, album.name)
        text(R.id.browserArtist, "${album.artist} · ${albumIndex + 1}/${lib.albums.size}")
    }

    private fun rate(detents: Int) {
        val path = service?.current?.path ?: return
        val stars = (ratings.getInt(path, 0) + detents).coerceIn(0, 5)
        ratings.edit().putInt(path, stars).apply()
        updatePlaying()
    }

    private fun searchPage(query: String, selected: Int): Page {
        val hits = lib.songs.filter {
            query.isNotEmpty() && "${it.title} ${it.artist} ${it.album}".contains(query, true)
        }
        val letters = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZ 0123456789".toList()
        return Page("Buscar: $query", listOf(
            Item("Ver ${hits.size} resultados") { songs(query, hits) },
            Item("Borrar letra") { replace(searchPage(query.dropLast(1), 1)) }
        ) + letters.mapIndexed { i, c ->
            Item(if (c == ' ') "Espacio" else "$c") { replace(searchPage(query + c, i + 2)) }
        }, selected)
    }

    private fun settings(selected: Int): Page {
        val p = service
        val sleep = p?.sleepMinutes ?: 0
        return Page("Ajustes", listOf(
            Item("Aleatorio: ${if (p?.shuffle == true) "Sí" else "No"}") {
                p?.let { it.shuffle = !it.shuffle }
                replace(settings(0))
            },
            Item("Repetir: ${listOf("No", "Una", "Todas")[p?.repeatMode ?: 0]}") {
                p?.let { it.repeatMode = (it.repeatMode + 1) % 3 }
                replace(settings(1))
            },
            Item("Ecualizador: ${p?.presetName ?: "No"}") {
                p?.nextPreset()
                replace(settings(2))
            },
            Item("Apagado: ${if (sleep == 0) "No" else "$sleep min"}") {
                p?.sleepMinutes = when (sleep) { 0 -> 15; 15 -> 30; 30 -> 60; 60 -> 120; else -> 0 }
                replace(settings(3))
            },
            Item("Clic: ${if (wheel.clicker) "Sí" else "No"}") {
                wheel.clicker = !wheel.clicker
                replace(settings(4))
            },
            Item("${lib.songs.size} canciones, ${lib.albums.size} álbumes") {},
            Item("%.1f GB libres".format(
                Environment.getExternalStorageDirectory().usableSpace / 1e9)) {}
        ), selected)
    }

    private fun elapsed() =
        watchTotal + if (watchStart > 0) SystemClock.elapsedRealtime() - watchStart else 0L

    private fun stopwatch(selected: Int): Page = Page("Cronómetro", listOf(
        Item(time(elapsed().toInt())) {},
        Item(if (watchStart > 0) "Parar" else "Iniciar") {
            if (watchStart > 0) {
                watchTotal = elapsed()
                watchStart = 0L
            } else watchStart = SystemClock.elapsedRealtime()
            replace(stopwatch(1))
        },
        Item("Reiniciar") {
            watchTotal = 0L
            watchStart = 0L
            replace(stopwatch(2))
        }
    ), selected)

    // --- Pantalla ---

    private fun text(id: Int, value: CharSequence?) { findViewById<TextView>(id).text = value }

    private fun showScreen(index: Int) {
        flipper.displayedChild = index
        mode = PROGRESS
        refresh()
    }

    private fun render() {
        val page = stack.last()
        menu.show(page.labels, page.selected)
        val icon = service?.let {
            if (it.current == null) "" else if (it.playing) "▸ " else "‖ "
        } ?: ""
        heading.text = icon + when (flipper.displayedChild) {
            1 -> "Ahora suena"; 2 -> "Carrusel"; else -> page.title }
        page.items[page.selected].art?.let { preview.show(bitmaps.get(it)) }
    }

    private fun refresh() {
        render()
        if (nowPlaying) updatePlaying()
        if (browsing) updateBrowser()
    }

    private fun updatePlaying() {
        val player = service ?: return
        val song = player.current
        if (song == null) text(R.id.track, "Nada sonando")
        else {
            if (song != shown) {
                shown = song
                text(R.id.track, song.title)
                text(R.id.artist, song.artist)
                text(R.id.album, song.album)
                coverView.bitmap = song.art?.let { bitmaps.get(it) }
            }
            text(R.id.counter, "${player.index + 1} de ${player.queue.size}")
        }
        if (mode == VOLUME) {
            bar.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            bar.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            text(R.id.elapsed, "Volumen")
            text(R.id.remaining, "")
        } else {
            bar.max = player.duration
            bar.progress = player.position
            text(R.id.elapsed, time(player.position))
            text(R.id.remaining, "-" + time(player.duration - player.position))
        }
        val rating = song?.let { ratings.getInt(it.path, 0) } ?: 0
        text(R.id.mode, when (mode) {
            SEEK -> "◂ Buscar ▸"
            RATING -> "★".repeat(rating) + "☆".repeat(5 - rating)
            else -> ""
        })
    }

    private fun time(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

    // Si la selección no tiene carátula, desfilan las de la biblioteca
    private fun slide() {
        val page = stack.last()
        if (page.items[page.selected].art != null) return
        val arts = lib.albums.mapNotNull { artOf(it.songs) }
        if (arts.isNotEmpty()) preview.show(bitmaps.get(arts[slideIndex++ % arts.size]))
    }

    // --- Dial ---

    override fun onScroll(detents: Int, accel: Int) {
        if (browsing) {
            albumIndex = (albumIndex + detents).coerceIn(0, maxOf(0, lib.albums.lastIndex))
            updateBrowser()
        } else if (!nowPlaying) {
            val page = stack.last()
            page.selected = (page.selected + detents * accel).coerceIn(0, page.items.lastIndex)
            render()
        } else if (mode == RATING) {
            rate(detents)
        } else if (mode == SEEK) {
            service?.let { it.seek(it.position + detents * accel * 3000) }
        } else {
            val stream = AudioManager.STREAM_MUSIC
            val volume = (audio.getStreamVolume(stream) + detents)
                .coerceIn(0, audio.getStreamMaxVolume(stream))
            audio.setStreamVolume(stream, volume, 0)
            mode = VOLUME
            handler.removeCallbacks(hideVolume)
            handler.postDelayed(hideVolume, 3000)
            updatePlaying()
        }
    }

    override fun onKey(key: Key) {
        when (key) {
            Key.MENU -> if (flipper.displayedChild != 0) showScreen(0)
                else if (stack.size > 1) { stack.removeAt(stack.lastIndex); render() }
            Key.SELECT -> if (nowPlaying) {
                mode = (mode + 1) % 4 // progreso, volumen, búsqueda, valoración
                handler.removeCallbacks(hideVolume)
                updatePlaying()
            } else if (browsing) {
                lib.albums.getOrNull(albumIndex)?.let { showScreen(0); songs(it.name, it.songs) }
            } else stack.last().let { it.items[it.selected].action() }
            Key.PLAY -> service?.toggle()
            Key.NEXT -> service?.next()
            Key.PREV -> service?.previous()
        }
    }

    override fun onHold(key: Key, repeat: Int) {
        if (key == Key.SELECT && flipper.displayedChild == 0) {
            stack.last().let { it.items[it.selected].song }?.let {
                onTheGo.add(it)
                heading.text = "Añadida a En marcha"
            }
        } else if (key == Key.MENU) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            showScreen(0)
        } else if (key == Key.NEXT || key == Key.PREV) {
            service?.let { it.seek(it.position + if (key == Key.NEXT) 5000 else -5000) }
        }
    }

    // --- Ciclo de vida ---

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        service?.onChange = null
        unbindService(connection)
        unregisterReceiver(battery)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    private companion object {
        const val PROGRESS = 0
        const val VOLUME = 1
        const val SEEK = 2
        const val RATING = 3
    }
}
