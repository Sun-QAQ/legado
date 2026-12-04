package io.legado.app.data.entities

data class AiConversationPreview(val kind: Kind, val text: String? = null) {
    enum class Kind {
        TEXT, IMAGE, ATTACHMENT, BOOKS, SOURCES, VOICE
    }
}
