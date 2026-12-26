package app.hamstern.server.api

import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequest(
    val name: String,
    val email: String,
    val password: String,
    val registrationCode: String? = null,
)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class CodeLoginRequest(val code: String)

/** [text] steckt im QR-Code, [qr] ist er fertig gezeichnet als SVG. */
@Serializable
data class LoginCodeResponse(val text: String, val qr: String, val expiresIn: Long)

/** [state]: "open", "used" oder "none" (abgelaufen oder keiner angezeigt). */
@Serializable
data class LoginCodeStateResponse(val state: String)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class TokenResponse(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long,
    val user: UserDto,
)

@Serializable
data class UserDto(
    val id: String,
    val name: String,
    val email: String,
    val hasAvatar: Boolean,
    val createdAt: String,
)

@Serializable
data class UpdateProfileRequest(val name: String)

@Serializable
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)

@Serializable
data class DeleteAccountRequest(val password: String)

@Serializable
data class HealthResponse(val status: String, val database: String, val version: String)
