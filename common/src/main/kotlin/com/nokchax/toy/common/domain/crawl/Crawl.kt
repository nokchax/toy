package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.exception.botError
import jakarta.persistence.*
import java.time.ZonedDateTime

@Entity
@Table(name = "crawls")
class Crawl(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "page_id")
    val page: Page,

    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false, length = 64)
    val name: String,

    @Column(nullable = false, length = 512)
    val selector: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val selectorType: SelectorType = SelectorType.CSS,

    cron: String,
    notifyMode: NotifyMode = NotifyMode.NEW_ITEMS,
    fetchMethod: FetchMethod = FetchMethod.HTTP,
) : BaseEntity() {

    @Column(nullable = false, length = 64)
    var cron: String = cron
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var notifyMode: NotifyMode = notifyMode
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var fetchMethod: FetchMethod = fetchMethod
        protected set

    @Column(nullable = false, length = 5)
    var active: Boolean = true
        protected set

    @Column(nullable = false, length = 5)
    var trackValue: Boolean = false
        protected set

    var nextRunAt: ZonedDateTime? = null
        protected set

    var lastRunAt: ZonedDateTime? = null
        protected set

    @Column(nullable = false)
    var failCount: Int = 0
        protected set

    @Column(length = 64)
    var lastHash: String? = null
        protected set

    @Column(length = SNAPSHOT_LENGTH)
    var lastSnapshot: String? = null
        protected set

    @OneToMany(mappedBy = "crawl", cascade = [CascadeType.ALL], orphanRemoval = true)
    @OrderBy("seq")
    val filters: MutableList<Filter> = mutableListOf()

    fun nextRunAfter(now: ZonedDateTime): ZonedDateTime? = CronSchedule.next(cron, now)

    fun schedule(now: ZonedDateTime) {
        nextRunAt = nextRunAfter(now)
    }

    fun changeCron(cron: String, now: ZonedDateTime) {
        this.cron = CronSchedule.normalize(cron)
        schedule(now)
    }

    fun activate(now: ZonedDateTime) {
        active = true
        failCount = 0
        schedule(now)
    }

    fun deactivate() {
        active = false
    }

    fun changeMode(mode: NotifyMode) {
        notifyMode = mode
    }

    fun changeFetchMethod(method: FetchMethod) {
        fetchMethod = method
    }

    fun changeTrackValue(track: Boolean) {
        trackValue = track
    }

    fun markBaseline(now: ZonedDateTime, hash: String, snapshot: String) {
        lastRunAt = now
        lastHash = hash
        lastSnapshot = snapshot
        schedule(now)
    }

    fun addFilter(op: FilterOp, pattern: String, field: FilterField = FilterField.TEXT): Filter {
        op.validate(pattern)
        if (filters.size >= MAX_FILTERS) botError("필터는 ${MAX_FILTERS}개까지다옹")

        val seq = (filters.maxOfOrNull { it.seq } ?: 0) + 1
        return Filter(this, seq, op, pattern, field).also { filters.add(it) }
    }

    fun removeFilter(seq: Int) {
        if (!filters.removeIf { it.seq == seq }) botError("${seq}번 필터가 없다옹")
    }

    companion object {
        const val MAX_FILTERS = 10
        const val SNAPSHOT_LENGTH = 4000
    }
}
