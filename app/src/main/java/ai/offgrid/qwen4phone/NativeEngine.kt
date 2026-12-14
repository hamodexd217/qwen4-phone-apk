package ai.offgrid.qwen4phone

object NativeEngine {
    init {
        System.loadLibrary("qwen4phone")
    }

    external fun nativeVersion(): String
    external fun nativeLoad(modelPath: String, contextSize: Int, threads: Int): String
    external fun nativeGenerate(prompt: String, maxTokens: Int): String
    external fun nativeUnload()
    external fun nativeShutdown()
}
