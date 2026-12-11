package cz.vymak.lampyris.ui.editor

/** What the editor of a new transaction starts by itself once it is shown (launcher shortcuts). */
enum class EditorAutoStart {
    /** Take a photo of a receipt for the AI ("Načíst účtenku"). */
    RECEIPT_CAMERA,

    /** Start the system speech recognizer for "Zadat větou" ("Nadiktovat"). */
    VOICE,
}
