package com.taocrypt.micmask

/**
 * test20：伴奏抓取的版权使用须知。免责声明页（DisclaimerPage「伴奏抓取」一节）与第一次把伴奏来源切到「抓取」时的确认框共用这段文字；
 * 确认框里点「我已了解」后记住（Prefs.main [KEY]），不再弹；取消则不切换。App 调音台卡与调音台悬浮窗两个入口都经这里。
 */
object AccCapNotice {
    const val KEY = "acc_cap_notice_ok"
    fun title(): String = tr("伴奏抓取使用须知")
    fun text(): String = tr("伴奏抓取功能仅供在通话、直播、游戏语音中为自己的声音配乐等个人合法用途。禁止利用本功能录制、转存、传播其他 App 中受版权保护的音乐、视频或其他音源，或借此规避任何版权保护措施；由此产生的侵权及其他一切法律后果由使用者自行承担，与本软件及开发者无关。")
    fun acked(ctx: android.content.Context): Boolean = Prefs.main(ctx).getBoolean(KEY, false)
    fun ack(ctx: android.content.Context) { Prefs.main(ctx).edit().putBoolean(KEY, true).apply(); L.i("伴奏抓取使用须知：用户已了解") }
}
