package com.taocrypt.micmask

/**
 * a16fix：「高级参数变了，重新加载模型」的合并 / 排队（纯逻辑，单测见 A16LiveFixTest）。
 *
 * 以前每次调参数都起一个 engine-retune 线程排在 engineLock 后面；第一次卡住时后面的全部跟着等（ph-2017 20:14:26–57）。
 * 现在：同一时刻最多一次在做（running）、一次在排队（waiting）。排队中的请求被后来的取代（id / 启动序号换成最新的），
 * 不再多起线程；正在做的那次不打断（打断加载中的 ORT 会话不安全）。
 */
class RetuneQueue {
    /** [spawn] = 调用方要起一个工作线程；[superseded] = 被取代的排队请求 id；[busy] = 正在做的请求 id */
    data class Request(val id: Long, val spawn: Boolean, val superseded: Long?, val busy: Long?)
    /** 工作线程拿到锁后领到的任务：最新请求的 [id] / [seq]，[merged] = 合并进来的请求数（含自己），[queuedNs] = 最早一次排队时刻 */
    data class Job(val id: Long, val seq: Long, val merged: Int, val queuedNs: Long)

    private var nextId = 0L
    private var waitId = 0L
    private var waitSeq = 0L
    private var waitCount = 0
    private var waitSinceNs = 0L
    private var runningId = 0L

    @Synchronized fun request(seq: Long, nowNs: Long): Request {
        val id = ++nextId
        val prev = waitId.takeIf { it != 0L }
        if (prev == null) { waitCount = 0; waitSinceNs = nowNs }
        waitId = id; waitSeq = seq; waitCount++
        return Request(id, spawn = prev == null, superseded = prev, busy = runningId.takeIf { it != 0L })
    }

    /** 工作线程持锁后调用：领走排队中最新的请求；没有（已被别的工作线程领走）返回 null */
    @Synchronized fun begin(): Job? {
        if (waitId == 0L) return null
        val j = Job(waitId, waitSeq, waitCount, waitSinceNs)
        waitId = 0L; waitCount = 0
        runningId = j.id
        return j
    }

    @Synchronized fun end(id: Long) { if (runningId == id) runningId = 0L }

    @Synchronized fun pending(): Boolean = waitId != 0L
    @Synchronized fun running(): Long? = runningId.takeIf { it != 0L }
}
