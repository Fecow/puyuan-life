package com.fengkao.timetable.ui.grades

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengkao.timetable.TimetableApp
import com.fengkao.timetable.data.TermCalculator
import com.fengkao.timetable.data.TermSpec
import com.fengkao.timetable.data.local.Crypto
import com.fengkao.timetable.data.grades.CourseGradeItem
import com.fengkao.timetable.data.grades.GradeRecord
import com.fengkao.timetable.data.grades.GradeRepository
import com.fengkao.timetable.data.grades.GradeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GradeUiState(
    val snapshots: Map<TermSpec, GradeSnapshot> = emptyMap(),
    val selectedTerm: TermSpec = TermCalculator.autoTerm(),
    val loggedIn: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val offline: Boolean = false,
    /** 按 jxb_id 缓存的分项成绩，点开哪门拉哪门 */
    val gradeItems: Map<String, List<CourseGradeItem>> = emptyMap(),
    val expandedClassId: String? = null,
    val loadingItemsFor: String? = null,
) {
    val snapshot: GradeSnapshot?
        get() = snapshots[selectedTerm]
}

class GradeViewModel(app: Application) : AndroidViewModel(app) {
    private val container get() = (getApplication() as TimetableApp).container
    private val store get() = container.grades
    private val repository get() = container.gradeRepository
    private val settings get() = container.settings
    private val academicSession get() = container.academicSession

    private val _state = MutableStateFlow(
        GradeUiState(loggedIn = repository.hasSession())
    )
    val state: StateFlow<GradeUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun reload() {
        load()
    }

    fun selectTerm(term: TermSpec) {
        if (_state.value.busy || term == _state.value.selectedTerm) return
        // 换学期后展开状态与分项缓存都不再对应，一起清掉
        _state.update {
            it.copy(selectedTerm = term, message = null, error = false, expandedClassId = null, gradeItems = emptyMap())
        }
        refresh(term)
    }

    /**
     * 点击课程卡片：展开 / 收起该课的过程性考核、期末考核与总评。
     *
     * 分项必须按教学班（`jxb_id`）单独查，成绩总览接口本身只有总评，
     * 所以首次展开时才发请求，之后走缓存。
     */
    fun toggleGradeItems(record: GradeRecord) {
        val key = record.classId
        if (key.isBlank()) {
            _state.update {
                it.copy(message = "这门课没有教学班编号，刷新一次成绩后再试", error = true)
            }
            return
        }
        if (_state.value.expandedClassId == key) {
            _state.update { it.copy(expandedClassId = null) }
            return
        }
        _state.update { it.copy(expandedClassId = key) }
        if (_state.value.gradeItems.containsKey(key)) return
        val term = _state.value.selectedTerm
        viewModelScope.launch {
            _state.update { it.copy(loadingItemsFor = key) }
            when (val result = repository.fetchCourseGradeItems(term, key)) {
                is GradeRepository.ApiResult.Ok -> _state.update {
                    it.copy(gradeItems = it.gradeItems + (key to result.value), loadingItemsFor = null)
                }
                is GradeRepository.ApiResult.Err -> _state.update {
                    it.copy(loadingItemsFor = null, expandedClassId = null, message = result.message, error = true)
                }
            }
        }
    }

    fun refresh(term: TermSpec = _state.value.selectedTerm) {
        if (_state.value.busy) return
        _state.update { it.copy(selectedTerm = term, busy = true, message = null, error = false) }
        viewModelScope.launch {
            // 进程重启后 sessionReady 为 false，而本地保存的 Cookie 往往已经过期。
            // 原逻辑只有在「没有会话且没有 Cookie」时才重新登录，于是残存的过期 Cookie
            // 会让它跳过登录、直接拿旧凭据去请求，表现为成绩页失败而成绩明细正常
            //（后者走内存 CookieJar，会话失效会明确提示重新登录）。
            // 现在改为：只要本进程没有有效会话，且保存了账号密码，就先登录一次。
            // 只有 Cookie 没有密码的场景（网页导入）保持原样，不动。
            if (!repository.hasSession()) {
                val s = settings.first()
                val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
                if (s.account.isNotBlank() && password.isNotBlank()) {
                    repository.ensureSession(s.account, password)
                }
            }
            when (val result = repository.fetchGrades(term)) {
                is GradeRepository.Outcome.Success -> {
                    val snapshot = result.snapshot
                    if (snapshot != null) {
                        withContext(Dispatchers.IO) { store.save(snapshot) }
                        _state.update {
                            it.copy(
                                snapshots = it.snapshots + (term to snapshot),
                                selectedTerm = term,
                                loggedIn = true,
                                busy = false,
                                offline = false,
                                message = null,
                                error = false,
                            )
                        }
                    } else {
                        _state.update { it.copy(busy = false, message = "没有读取到成绩", error = true) }
                    }
                }
                is GradeRepository.Outcome.Failure -> {
                    val hasCache = _state.value.snapshots[term] != null
                    val sessionMissing = result.message.contains("登录")
                    _state.update {
                        it.copy(
                            busy = false,
                            loggedIn = if (sessionMissing) false else it.loggedIn,
                            offline = hasCache,
                            // 有缓存时也别把失败原因吞掉，否则只剩「刷新失败」四个字，
                            // 看不出是会话失效、HTTP 错误还是网络问题
                            message = if (hasCache) "刷新失败，已显示本地缓存：${result.message}" else result.message,
                            error = true,
                        )
                    }
                }
            }
        }
    }

    private fun load() {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) {
                store.terms().associateWith { term -> store.load(term) ?: store.loadLatest() }
                    .filterValues { it != null }
                    .mapNotNull { (term, snapshot) -> snapshot?.let { term to it } }
                    .toMap()
            }
            val selected = cached.keys.filter { term -> cached[term]?.records?.isNotEmpty() == true }
                .maxByOrNull(TermSpec::rank)
                ?: cached.keys.maxByOrNull(TermSpec::rank)
                ?: TermCalculator.autoTerm()
            _state.update {
                it.copy(
                    snapshots = cached,
                    selectedTerm = selected,
                    offline = cached.isNotEmpty(),
                    loggedIn = repository.hasSession(),
                )
            }
            refresh(selected)
        }
    }
}
