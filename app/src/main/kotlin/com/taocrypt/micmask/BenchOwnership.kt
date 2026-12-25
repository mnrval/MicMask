package com.taocrypt.micmask

/**
 * 测速结果归属（移植自 #29 的一部分）：迟到的测速 / 校准结果不覆盖用户的新选择。
 * 选择代数只在切换音色时加一，会话代数只在开始 / 停止变声时加一；改其它设置不作废测速。
 * 检查和写入在同一把锁里做，切换音色 / 开停变声时的加一也拿这把锁，所以「检查通过后、写入前」不会被换掉。
 * 锁里只放短小的写入（prefs、状态），不放测速本身。
 */
internal class BenchOwnership {
    data class Stamp(val selection: Long, val session: Long)
    data class Ticket(val stamp: Stamp, val number: Long)

    private val lock = Any()
    private var selection = 0L
    private var session = 0L
    private var number = 0L
    private var active: Ticket? = null

    fun snapshot() = synchronized(lock) { Stamp(selection, session) }
    fun selectionChanged() { synchronized(lock) { selection++ } }
    fun sessionChanged() { synchronized(lock) { session++ } }
    /** 在锁里执行（用于把「音色变了 → 选择代数加一」和界面状态更新放在一起） */
    fun <T> locked(block: () -> T): T = synchronized(lock) { block() }

    /** 开始一次测速：发一张新票，之前的票全部过期 */
    fun begin(): Ticket = synchronized(lock) { Ticket(Stamp(selection, session), ++number).also { active = it } }
    fun current(ticket: Ticket): Boolean = synchronized(lock) {
        active == ticket && ticket.number == number && ticket.stamp == Stamp(selection, session)
    }

    /** 票仍有效时在锁内执行 [write] 并返回 true；过期（换了音色 / 会话变了 / 有更新的测速）返回 false，不写 */
    fun publish(ticket: Ticket, write: () -> Unit): Boolean = synchronized(lock) {
        if (!current(ticket)) return false
        write()
        true
    }

    /** 实时变声的测速摘要：只要还是同一次会话就写（热切换音色后的最终摘要也属于这次会话） */
    fun publishSession(stamp: Stamp, write: () -> Unit): Boolean = synchronized(lock) {
        if (stamp.session != session) return false
        write()
        true
    }

    /** 收尾：只清自己的忙态；返回 false = 已有更新的测速接手，别动忙态 */
    fun finish(ticket: Ticket): Boolean = synchronized(lock) {
        if (active != ticket) return false
        active = null
        true
    }
}
