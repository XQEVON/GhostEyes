package com.example.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Прямые действия с телефоном без нажатий по экрану: быстро и надёжно. Каждое возвращает текст-результат. */
object Actions {
    private var torchOn = false

    private fun go(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { false }

    fun alarm(ctx: Context, h: Int, m: Int, label: String): String {
        val ok = go(ctx, Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        return if (ok) "будильник на %02d:%02d установлен".format(h, m) else "не удалось поставить будильник"
    }

    fun timer(ctx: Context, sec: Int): String {
        val ok = go(ctx, Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, sec).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        return if (ok) "таймер на $sec сек запущен" else "не удалось запустить таймер"
    }

    fun torch(ctx: Context, on: Boolean): String = try {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on); torchOn = on
        if (on) "фонарик включён" else "фонарик выключен"
    } catch (e: Exception) { "фонарик недоступен" }

    fun torchToggle(ctx: Context): String = torch(ctx, !torchOn)

    fun volume(ctx: Context, dir: String): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val d = when (dir) {
            "up" -> AudioManager.ADJUST_RAISE
            "down" -> AudioManager.ADJUST_LOWER
            else -> AudioManager.ADJUST_TOGGLE_MUTE
        }
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d, AudioManager.FLAG_SHOW_UI)
        return "громкость: $dir"
    }

    fun webSearch(ctx: Context, q: String): String =
        if (go(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))))
            "поиск открыт: $q" else "не удалось открыть поиск"

    fun openUrl(ctx: Context, url: String): String {
        val u = if (url.startsWith("http", true)) url else "https://$url"
        return if (go(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(u)))) "открыта ссылка: $u" else "не удалось открыть ссылку"
    }

    fun navigate(ctx: Context, q: String): String =
        if (go(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q)))))
            "карта открыта: $q" else "не удалось открыть карту"

    fun dial(ctx: Context, number: String): String =
        if (go(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))))
            "набор номера открыт: $number" else "не удалось открыть набор номера"

    fun copy(ctx: Context, text: String): String {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("GhostEyes", text))
        return "скопировано в буфер"
    }

    fun info(ctx: Context): String {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val free = StatFs(Environment.getDataDirectory().path).availableBytes / 1_073_741_824.0
        val now = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())
        val charge = if (plugged) ", заряжается" else ""
        return "Батарея ${if (lvl < 0) "?" else (lvl * 100 / scale).toString()}%$charge. Свободно " +
            "%.1f ГБ. Сейчас $now".format(free)
    }
}
