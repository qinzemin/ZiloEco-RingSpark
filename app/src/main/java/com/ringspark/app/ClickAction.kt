package com.ringspark.app

enum class ClickAction(val prefValue: String) {
    OFF("off"),
    FLASH_NOTES("flash_notes");

    companion object {
        fun fromPref(value: String?): ClickAction = when (value) {
            OFF.prefValue -> OFF
            else -> FLASH_NOTES
        }
    }
}
