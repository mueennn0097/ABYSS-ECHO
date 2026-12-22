package com.example.domain.validation

object DestinationValidator {
    fun isSafeDialDestination(raw: String): Boolean {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return false
        return cleaned.matches(Regex("^[+]?[0-9\\-()\\s]{3,24}$"))
    }
}
