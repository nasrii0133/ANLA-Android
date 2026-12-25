package com.nasrii0133.anla.auth

object AuthInputValidator {

    private const val MIN_PASSWORD_LENGTH = 6
    private val emailRegex = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun validateEmail(rawEmail: String): String? {
        val email = rawEmail.trim()
        if (email.isEmpty()) {
            return "Lütfen e-posta adresinizi girin."
        }
        if (!emailRegex.matches(email)) {
            return "Lütfen geçerli bir e-posta adresi girin."
        }
        return null
    }

    fun validateSignInPassword(password: String): String? {
        if (password.isBlank()) {
            return "Lütfen şifrenizi girin."
        }
        return null
    }

    fun validateSignUpPassword(password: String, confirmPassword: String): String? {
        if (password.isBlank()) {
            return "Lütfen bir şifre belirleyin."
        }
        if (password.length < MIN_PASSWORD_LENGTH) {
            return "Şifreniz en az $MIN_PASSWORD_LENGTH karakter olmalıdır."
        }
        if (password != confirmPassword) {
            return "Girdiğiniz şifreler eşleşmiyor."
        }
        return null
    }
}
