package ch.rolfwalker.travelbuddy.update

internal object UpdateTexts {
    fun downloadFailed(detail: String?) = "Download fehlgeschlagen" + (detail?.let { " ($it)." } ?: ".")
    fun installFailed(detail: String?) = "Installation fehlgeschlagen" + (detail?.let { ": $it" } ?: ".")
    fun conflict() = "Installation nicht möglich: Die APK ist anders signiert oder passt nicht zu diesem Gerät."
}
