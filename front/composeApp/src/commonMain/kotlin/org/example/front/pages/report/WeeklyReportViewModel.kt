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
import org.example.front.model.SseStreamEvent

internal class WeeklyReportViewModel(
    private val userId: Long,
    private val useCase: WeeklyReportUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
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
            _state.update { current ->
                if (result.isSuccess) {
                    current.copy(isInterpreting = false)
                } else {
                    current.copy(
                        isInterpreting = false,
                        interpretationError = result.exceptionOrNull()?.message
                            ?: "AI 解读生成失败",
                    )
                }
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
                    !event.delta.isNullOrBlank() -> current.interpretation + event.delta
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