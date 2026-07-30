package com.renamekk.convertor.core

/**
 * Every failure the user can hit is modelled explicitly so the UI can offer a concrete
 * next action instead of a stack trace.
 */
sealed class DocError(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** File is not one of PDF / DOC / DOCX. */
    class UnsupportedFormat(val detected: String?) :
        DocError("Unsupported format: ${detected ?: "unknown"}")

    /** Structurally broken beyond recovery. */
    class Corrupted(val details: String, cause: Throwable? = null) :
        DocError("Corrupted document: $details", cause)

    /** Encrypted and we do not have the password (yet). */
    class PasswordRequired(val wrongPassword: Boolean = false) :
        DocError(if (wrongPassword) "Wrong password" else "Password required")

    /** Owner password / permission flags forbid the requested change. */
    class PermissionDenied(val details: String) : DocError("Not permitted: $details")

    /** Too large to process within the memory budget. */
    class TooLarge(val bytes: Long, val limit: Long) :
        DocError("Document too large: $bytes bytes (limit $limit)")

    /** The source URI is gone or the grant expired. */
    class SourceUnavailable(val details: String, cause: Throwable? = null) :
        DocError("Source unavailable: $details", cause)

    /** Target is read-only; caller should offer "Save as". */
    class ReadOnly(val details: String) : DocError("Read-only: $details")

    /** Save produced a file that failed verification; the original was left untouched. */
    class VerificationFailed(val details: String) :
        DocError("Saved result failed verification: $details")

    /** The user cancelled a long operation. */
    class Cancelled : DocError("Cancelled")

    /** A requested edit cannot be performed safely on this particular document. */
    class EditNotPossible(val details: String) : DocError("Edit not possible: $details")

    class Io(val details: String, cause: Throwable? = null) : DocError("I/O error: $details", cause)
}

/**
 * Non-fatal issues discovered while parsing or saving. These are surfaced to the user
 * *before* a save so they know exactly what will be lost or approximated.
 */
data class DocWarning(
    val code: Code,
    val detail: String = "",
) {
    enum class Code {
        UNSUPPORTED_CONTENT,
        FONT_SUBSTITUTED,
        SCANNED_PDF,
        OCR_APPROXIMATE,
        LAYOUT_APPROXIMATE,
        DIGITAL_SIGNATURE,
        TEXT_NOT_EDITABLE,
        DOC_WRITE_BACK_UNSAFE,
        MACROS_STRIPPED,
        IMAGE_DROPPED,
        ENCRYPTED_PERMISSIONS,
    }
}
