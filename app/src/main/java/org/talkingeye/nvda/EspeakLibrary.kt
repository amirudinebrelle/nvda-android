package org.talkingeye.nvda

/**
 * Loads the eSpeak NG library into the process before Python tries to open it.
 *
 * Python reaches the library through ctypes, and the safest way to make sure the file is the
 * one Gradle packaged is to let Android load it first: System.loadLibrary resolves it from the
 * app's own library directory with the app's linker namespace. After that, ctypes opening the
 * same soname simply gets the handle that already exists, so the Python side no longer depends
 * on how the interpreter would have found the file by itself.
 *
 * The result is returned rather than thrown so the caller can put the real reason in the log.
 */
object EspeakLibrary {

    private const val NAME = "espeak-ng"

    @Volatile
    private var state: String? = null

    @JvmStatic
    @Synchronized
    fun load(): String {
        state?.let { return it }
        val result = try {
            System.loadLibrary(NAME)
            "ok"
        } catch (problem: Throwable) {
            problem.javaClass.simpleName + ": " + problem.message
        }
        state = result
        DiagnosticLog.add("EspeakLibrary load: $result")
        return result
    }

    @JvmStatic
    fun isLoaded(): Boolean = state == "ok"
}
