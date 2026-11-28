package dev.koememo.phone

// JNI entry point used by fun_vad.cpp.
internal object FunVad {
    init { System.loadLibrary("koe_fun_vad") }
    external fun detect(model: String, samples: FloatArray): IntArray
}
