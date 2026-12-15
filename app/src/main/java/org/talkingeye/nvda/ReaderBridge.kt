package org.talkingeye.nvda

/**
 * The Kotlin side of NVDA's commands.
 *
 * NVDA's Python decides which command a gesture runs and names it; when the command needs an
 * Android call, it comes back here, because only the running accessibility service can click a
 * node or press Home.
 */
object ReaderBridge {

    @Volatile
    private var service: ReaderService? = null

    fun attach(reader: ReaderService) {
        service = reader
    }

    fun detach(reader: ReaderService) {
        if (service === reader) service = null
    }

    @JvmStatic
    fun run(action: String): Boolean = service?.runCommand(action) ?: false

    /**
     * The text on screen, in reading order, as a JSON array of strings.
     *
     * The review cursor and say all both need the content, and only the running accessibility
     * service can see it, so Python asks for it here instead of keeping a stale copy.
     */
    @JvmStatic
    fun reviewContent(): String = service?.reviewContentJson() ?: "[]"
}
