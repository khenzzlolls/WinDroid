#include <jni.h>
#include <string>

extern "C"
JNIEXPORT jstring JNICALL
Java_com_windroid_app_CppBridge_nativeVersion(JNIEnv* env, jclass /* clazz */) {
    const std::string version = "C++17 native module ready";
    return env->NewStringUTF(version.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_windroid_app_CppBridge_nativeAdd(JNIEnv* /* env */, jclass /* clazz */, jint a, jint b) {
    return a + b;
<<<<<<< HEAD
<<<<<<< HEAD
<<<<<<< HEAD
}
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
