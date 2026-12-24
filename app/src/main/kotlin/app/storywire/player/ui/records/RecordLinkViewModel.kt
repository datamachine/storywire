package app.storywire.player.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordLinkValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

fun interface RecordLinkAction {
    suspend fun link(recordBookId: String, catalogBookId: String, partMapping: Map<String, String>): Result<Unit>
}

data class RecordLinkUiState(
    val source: RecordBook,
    val suggestions: List<Book> = emptyList(),
    val selectedTarget: Book? = null,
    val sourceToTargetPartIds: Map<String, String> = emptyMap(),
    val canLink: Boolean = false,
    val isSaving: Boolean = false,
    val linked: Boolean = false,
    val validationError: String? = null,
    val error: String? = null,
)

/** Explicit source-to-target mapping workflow. Suggestions are never treated as approval. */
class RecordLinkViewModel(
    source: RecordBook,
    suggestions: List<Book>,
    private val linkAction: RecordLinkAction,
    private val operationScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val scope: CoroutineScope get() = operationScope ?: viewModelScope

    private val _uiState = MutableStateFlow(
        RecordLinkUiState(source = source, suggestions = suggestions.sortedBy { it.title.lowercase() }),
    )
    val uiState: StateFlow<RecordLinkUiState> = _uiState.asStateFlow()
    val ui: StateFlow<RecordLinkUiState> = uiState

    fun selectTarget(catalogBookId: String?) {
        val selected = _uiState.value.suggestions.firstOrNull { it.id == catalogBookId }
        _uiState.update {
            it.copy(
                selectedTarget = selected,
                sourceToTargetPartIds = emptyMap(),
                canLink = false,
                linked = false,
                validationError = if (selected == null) "Choose a catalog book before mapping parts" else null,
                error = null,
            )
        }
    }

    fun setPartMapping(sourcePartId: String, targetPartId: String?) {
        val mapping = _uiState.value.sourceToTargetPartIds.toMutableMap().apply {
            if (targetPartId.isNullOrBlank()) remove(sourcePartId) else put(sourcePartId, targetPartId)
        }
        updateValidation(mapping)
    }

    fun link() {
        val state = _uiState.value
        if (state.isSaving || state.linked) return
        val target = state.selectedTarget
        if (target == null) {
            _uiState.update { it.copy(validationError = "Choose a catalog book before linking") }
            return
        }
        val validated = validate(state.source, target, state.sourceToTargetPartIds)
        if (validated.isFailure) {
            _uiState.update { it.copy(validationError = validated.exceptionOrNull()?.message ?: "Complete the part mapping") }
            return
        }
        _uiState.update { it.copy(isSaving = true, validationError = null, error = null) }
        scope.launch(ioDispatcher) {
            try {
                val result = linkAction.link(state.source.id, target.id, validated.getOrThrow().sourceToTargetPartIds)
                result.fold(
                    onSuccess = { _uiState.update { it.copy(isSaving = false, linked = true, error = null) } },
                    onFailure = { failure -> _uiState.update { it.copy(isSaving = false, error = failure.message ?: "Could not link records") } },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                _uiState.update { it.copy(isSaving = false, error = failure.message ?: "Could not link records") }
            }
        }
    }

    private fun updateValidation(mapping: Map<String, String>) {
        val state = _uiState.value
        val target = state.selectedTarget
        val validation = if (target == null) {
            Result.failure(IllegalArgumentException("Choose a catalog book before mapping parts"))
        } else {
            validate(state.source, target, mapping)
        }
        _uiState.update {
            it.copy(
                sourceToTargetPartIds = mapping,
                canLink = validation.isSuccess,
                validationError = validation.exceptionOrNull()?.message,
                linked = false,
                error = null,
            )
        }
    }

    private fun validate(source: RecordBook, target: Book, mapping: Map<String, String>) =
        RecordLinkValidation.validate(source.layout, target.toMediaLayout(), mapping)
}

private fun Book.toMediaLayout(): MediaLayout = MediaLayout.fromParts(
    parts.map { part ->
        LayoutPart(part.id, part.durationMs.takeUnless { it == BookMath.UNKNOWN_DURATION_MS })
    },
)
