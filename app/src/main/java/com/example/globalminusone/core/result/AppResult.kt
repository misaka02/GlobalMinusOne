package com.example.globalminusone.core.result

import kotlinx.coroutines.CancellationException

/**
 * Lightweight sealed result envelope for external I/O, network, permission,
 * privilege, and persistence boundaries. Zero reflection or stack allocation overhead.
 */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

enum class AppErrorKind {
    NETWORK,
    AUTH,
    PERMISSION,
    PRIVILEGE,
    STORAGE,
    CONFLICT,
    VALIDATION,
    PLATFORM
}

data class AppError(
    val kind: AppErrorKind,
    val code: String,
    val userMessage: String,
    val diagnosticDetail: String = "",
    val recoverable: Boolean = true,
    val cause: Throwable? = null
)

val <T> AppResult<T>.isSuccess: Boolean
    get() = this is AppResult.Success

val <T> AppResult<T>.isFailure: Boolean
    get() = this is AppResult.Failure

fun <T> AppResult<T>.getOrNull(): T? = (this as? AppResult.Success)?.value

fun <T> AppResult<T>.errorOrNull(): AppError? = (this as? AppResult.Failure)?.error

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(value))
    is AppResult.Failure -> this
}

inline fun <T, R> AppResult<T>.fold(
    onSuccess: (T) -> R,
    onFailure: (AppError) -> R
): R = when (this) {
    is AppResult.Success -> onSuccess(value)
    is AppResult.Failure -> onFailure(error)
}

fun Throwable.toAppError(
    kind: AppErrorKind,
    code: String,
    userMessage: String,
    diagnosticDetail: String = message.orEmpty(),
    recoverable: Boolean = true
): AppError {
    if (this is CancellationException || this is Error) throw this
    return AppError(
        kind = kind,
        code = code,
        userMessage = userMessage,
        diagnosticDetail = diagnosticDetail,
        recoverable = recoverable,
        cause = this
    )
}

fun <T> Result<T>.toAppResult(
    kind: AppErrorKind,
    code: String,
    userMessage: String,
    recoverable: Boolean = true
): AppResult<T> = fold(
    onSuccess = { AppResult.Success(it) },
    onFailure = { throwable ->
        AppResult.Failure(
            throwable.toAppError(
                kind = kind,
                code = code,
                userMessage = userMessage,
                recoverable = recoverable
            )
        )
    }
)
