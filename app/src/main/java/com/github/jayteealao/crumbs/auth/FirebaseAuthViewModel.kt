package com.github.jayteealao.crumbs.auth

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.jayteealao.crumbs.di.DebugBuild
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class FirebaseAuthViewModel
    @Inject
    constructor(
        private val gateway: AuthGateway,
        private val coordinator: CredentialManagerCoordinator,
        @param:DebugBuild private val isDebugBuild: Boolean,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow<AuthUiState>(AuthUiState.SignedOut)
        val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                gateway.currentUser.collect { user ->
                    if (user != null) {
                        _uiState.value = AuthUiState.Authenticated(user.uid, user.email)
                    } else if (_uiState.value is AuthUiState.Authenticated) {
                        _uiState.value = AuthUiState.SignedOut
                    }
                }
            }
        }

        fun onGoogleSignInClicked(activity: Activity) {
            viewModelScope.launch {
                _uiState.value = AuthUiState.SigningIn
                when (val result = coordinator.signInWithGoogle(activity)) {
                    AuthResult.Success -> {
                        // currentUser flow will promote to Authenticated.
                    }

                    is AuthResult.CollisionRequiresEmail -> {
                        _uiState.value = AuthUiState.CollisionRequiresEmailLink(result.pendingGoogleIdToken)
                    }

                    AuthResult.InvalidCredentials -> {
                        _uiState.value = AuthUiState.Error("Incorrect email or password. Please try again.")
                    }

                    AuthResult.NetworkError -> {
                        _uiState.value = AuthUiState.Error("Connection failed. Please check your internet connection and try again.")
                    }

                    is AuthResult.Unknown -> {
                        Timber.e(result.cause, "Google sign-in failed")
                        _uiState.value = AuthUiState.Error(signInFailureReason(result.cause, isDebugBuild))
                    }
                }
            }
        }

        fun onSignInWithEmailClicked() {
            // Manual entry path — surface the dialog without a pending Google token.
            if (_uiState.value !is AuthUiState.CollisionRequiresEmailLink) {
                _uiState.value = AuthUiState.EmailPasswordEntry
            }
        }

        fun onEmailPasswordSubmit(
            email: String,
            password: String,
        ) {
            viewModelScope.launch {
                val pendingToken =
                    (_uiState.value as? AuthUiState.CollisionRequiresEmailLink)
                        ?.pendingGoogleIdToken
                _uiState.value = AuthUiState.SigningIn
                when (val signIn = gateway.signInWithEmailPassword(email, password)) {
                    AuthResult.Success -> {
                        if (pendingToken != null && pendingToken.isNotEmpty()) {
                            // Recover from the collision: link the Google credential
                            // onto the now-authenticated E/P account so the user has
                            // a single auth identity going forward.
                            when (val link = gateway.linkGoogleToCurrentUser(pendingToken)) {
                                AuthResult.Success -> { /* currentUser flow promotes */ }

                                else -> {
                                    Timber.w("Auto-link after collision failed: $link")
                                    // Sign-in succeeded — user is authenticated even if
                                    // the link did not. currentUser flow will promote.
                                }
                            }
                        }
                    }

                    AuthResult.InvalidCredentials -> {
                        _uiState.value = AuthUiState.Error("Incorrect email or password. Please try again.")
                    }

                    AuthResult.NetworkError -> {
                        _uiState.value = AuthUiState.Error("Connection failed. Please check your internet connection and try again.")
                    }

                    is AuthResult.CollisionRequiresEmail -> {
                        _uiState.value = AuthUiState.Error("An account with this email already exists. Try signing in instead.")
                    }

                    is AuthResult.Unknown -> {
                        Timber.e(signIn.cause, "Email/password sign-in failed")
                        _uiState.value = AuthUiState.Error(signInFailureReason(signIn.cause, isDebugBuild))
                    }
                }
            }
        }

        fun onDismissCollision() {
            _uiState.value = AuthUiState.SignedOut
        }

        fun onSignOut() {
            viewModelScope.launch { gateway.signOut() }
        }
    }

private const val GENERIC_SIGN_IN_FAILURE =
    "Sign in failed. Please try again or contact support if the problem continues."

// Debug APKs are also published next to each release for sideloaders, so the cause
// shown on screen is capped; the full cause is still logged.
internal const val MAX_CAUSE_MESSAGE_LENGTH = 120

/**
 * The error copy for an unexpected sign-in failure. Release builds show the generic
 * copy only; debug builds append the cause's type and message (capped at
 * [MAX_CAUSE_MESSAGE_LENGTH] characters), so a configuration gap (such as a missing
 * Web OAuth client ID) reads on screen instead of only in logcat.
 */
internal fun signInFailureReason(
    cause: Throwable?,
    isDebug: Boolean,
): String {
    if (!isDebug || cause == null) return GENERIC_SIGN_IN_FAILURE
    val type = cause::class.simpleName ?: cause::class.java.name
    val message =
        cause.message?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it.length > MAX_CAUSE_MESSAGE_LENGTH) it.take(MAX_CAUSE_MESSAGE_LENGTH) + "…" else it
        }
    val detail = message?.let { "$type: $it" } ?: type
    return "$GENERIC_SIGN_IN_FAILURE ($detail)"
}
