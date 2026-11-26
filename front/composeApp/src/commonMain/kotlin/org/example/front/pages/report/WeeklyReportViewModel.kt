package org.example.front.pages.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.EdgeTextOutcome
import org.example.front.core.edge.UnavailableEdgeTextFallback
import org.example.front.core.edge.buildRuleWeeklyReportInterpretation
import org.example.front.model.SseStreamEvent

internal class WeeklyReportViewModel(
    private val userId: Long,
    private val useCase: WeeklyReportUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val edgeFallback: EdgeTextFallback = UnavailableEdgeTextFallback,
) : ViewModel() {
    private val _state = MutableStateFlow(WeeklyReportUiState())
    val state: StateFlow<WeeklyReportUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<WeeklyReportEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<WeeklyReportEffect> = _effects.asSharedFlow()

    private var loadJob: Job? = null
    private var interpretationJob: Job? = null

    fun dispatch(intent: WeeklyReportIntent) {
        when (intent) {
            WeeklyReportIntent.Load,
            WeeklyReportIntent.Retry -> load()
            WeeklyReportIntent.Interpret -> interpret()
            WeeklyReportIntent.CancelInterpretation -> cancelInterpretation()
        }
    }

    private fun load() {
        loadJob?.cancel()
        _state.update { it.copy(isLoading = true, error = null) }
        loadJob = viewModelScope.launch(dispatcher) {
            useCase.load(userId)
                .onSuccess { report ->
                    _state.update {
                        it.copy(report = report, isLoading = false, error = null)
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            error = error.message ?: "周报加载失败，请稍后重试",
                        )
                    }
                }
        }
    }

    private fun interpret() {
        val report = _state.value.report ?: return
        if (_state.value.isInterpreting || report.weekStart.isBlank()) return
        interpretationJob?.cancel()
        _state.update {
            it.copy(
                interpretation = "",
                interpretationSource = null,
                interpretationError = null,
                isInterpreting = true,
            )
        }
        interpretationJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCase.interpret(report.weekStart, ::handleEvent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
            val snapshot = _state.value
            val serverSucceeded = result.isSuccess &&
                snapshot.interpretation.isNotBlank() &&
                snapshot.interpretationError.isNullOrBlank()
            if (serverSucceeded) {
                _state.update { current ->
                    current.copy(
                        isInterpreting = false,
                        interpretationSource = current.interpretationSource ?: "SERVER_AI",
                    )
                }
                return@launch
            }

            val serverFailure = result.exceptionOrNull()?.message
                ?: snapshot.interpretationError
                ?: "AI 解读生成失败"

            if (edgeFallback.isEnabled()) {
                when (val edgeOutcome = edgeFallback.interpretWeeklyReport(report)) {
                    is EdgeTextOutcome.Success -> {
                        _state.update {
                            it.copy(
                                interpretation = edgeOutcome.text,
                                interpretationSource = "EDGE_MODEL",
                                interpretationError = null,
                                isInterpreting = false,
                            )
                        }
                        return@launch
                    }

                    is EdgeTextOutcome.Unavailable -> {
                        _state.update {
                            it.copy(
                                interpretation = buildRuleWeeklyReportInterpretation(report),
                                interpretationSource = "RULE",
                                interpretationError = "云端与端侧模型暂不可用（${edgeOutcome.reason}），已展示本地规则摘要",
                                isInterpreting = false,
                            )
                        }
                        return@launch
                    }
                }
            }

            _state.update {
                it.copy(
                    interpretation = buildRuleWeeklyReportInterpretation(report),
                    interpretationSource = "RULE",
                    interpretationError = "云端 AI 暂不可用（$serverFailure），已展示本地规则摘要",
                    isInterpreting = false,
                )
            }
        }
    }

    private suspend fun handleEvent(event: SseStreamEvent) {
        _state.update { current ->
            val payloadObject = event.payload as? JsonObject
            val resultObject = (payloadObject?.get("result") as? JsonObject) ?: payloadObject
            val finalText = resultObject
                ?.get("text")
                ?.let { it as? JsonPrimitive }
                ?.contentOrNull
            val source = resultObject
                ?.get("source")
                ?.let { it as? JsonPrimitive }
                ?.contentOrNull
            current.copy(
                interpretation = when {
                    !finalText.isNullOrBlank() -> finalText
                    !event.delta.isNullOrEmpty() -> current.interpretation + event.delta
                    else -> current.interpretation
                },
                interpretationSource = source ?: current.interpretationSource,
                interpretationError = if (event.isError) {
                    event.message ?: "AI 解读生成失败"
                } else {
                    current.interpretationError
                },
                isInterpreting = if (event.done || event.isError) false else current.isInterpreting,
            )
        }
    }

    private fun cancelInterpretation() {
        interpretationJob?.cancel()
        interpretationJob = null
        _state.update {
            it.copy(
                isInterpreting = false,
                interpretationError = if (it.interpretation.isBlank()) "已取消 AI 解读" else null,
            )
        }
    }

    override fun onCleared() {
        loadJob?.cancel()
        interpretationJob?.cancel()
        super.onCleared()
    }
}