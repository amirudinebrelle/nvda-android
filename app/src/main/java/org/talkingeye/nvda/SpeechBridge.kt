package org.talkingeye.nvda

object SpeechBridge {

    private var controller: SpeechController? = null

    @JvmStatic
    fun attach(value: SpeechController) {
        controller = value
    }

    @JvmStatic
    fun detach() {
        controller = null
    }

    @JvmStatic
    fun speak(text: String) {
        controller?.speak(text, false)
    }

    @JvmStatic
    fun speak(text: String, utteranceId: String) {
        controller?.speak(text, false, utteranceId)
    }

    @JvmStatic
    fun setRate(scale: Float) {
        controller?.setRate(scale)
    }

    @JvmStatic
    fun setPitch(scale: Float) {
        controller?.setPitch(scale)
    }

    @JvmStatic
    fun stop() {
        controller?.stop()
    }

    @JvmStatic
    fun setLanguage(tag: String) {
        controller?.updateLanguage(tag)
    }

    @JvmStatic
    fun isAttached(): Boolean = controller != null
}
