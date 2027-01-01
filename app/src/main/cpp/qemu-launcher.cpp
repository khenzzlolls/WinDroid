#include <jni.h>
#include <cerrno>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>
#include <fcntl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>
#include <time.h>

namespace {
std::string fromJava(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_windroid_app_CppBridge_nativeLaunchQemu(
        JNIEnv* env, jclass,
        jstring executableValue, jobjectArray arguments,
        jstring workingDirectoryValue, jstring logPathValue,
        jstring libraryPathValue) {
    const std::string executable = fromJava(env, executableValue);
    const std::string workingDirectory = fromJava(env, workingDirectoryValue);
    const std::string logPath = fromJava(env, logPathValue);
    const std::string libraryPath = fromJava(env, libraryPathValue);
    if (executable.empty() || workingDirectory.empty() || logPath.empty()) return -1;

    std::vector<std::string> values;
    values.emplace_back(executable);
    const jsize count = arguments == nullptr ? 0 : env->GetArrayLength(arguments);
    for (jsize i = 0; i < count; ++i) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(arguments, i));
        values.emplace_back(fromJava(env, item));
        if (item != nullptr) env->DeleteLocalRef(item);
    }

    std::vector<char*> argv;
    argv.reserve(values.size() + 1);
    for (auto& value : values) argv.push_back(const_cast<char*>(value.c_str()));
    argv.push_back(nullptr);

    const pid_t pid = fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        if (chdir(workingDirectory.c_str()) != 0) _exit(126);
        const int output = open(logPath.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
        if (output < 0) _exit(126);
        dup2(output, STDOUT_FILENO);
        dup2(output, STDERR_FILENO);
        close(output);
        if (!libraryPath.empty()) setenv("LD_LIBRARY_PATH", libraryPath.c_str(), 1);
        execv(executable.c_str(), argv.data());
        _exit(errno == ENOENT ? 127 : 126);
    }
    return static_cast<jint>(pid);
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_windroid_app_CppBridge_nativeIsQemuRunning(JNIEnv*, jclass, jint processId) {
    if (processId <= 0) return JNI_FALSE;
    int status = 0;
    const pid_t result = waitpid(static_cast<pid_t>(processId), &status, WNOHANG);
    if (result == 0) return JNI_TRUE;
    return JNI_FALSE;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_windroid_app_CppBridge_nativeStopQemu(JNIEnv*, jclass, jint processId) {
    if (processId <= 0) return JNI_FALSE;
    const pid_t pid = static_cast<pid_t>(processId);
    if (kill(pid, SIGTERM) != 0 && errno != ESRCH) return JNI_FALSE;
    // Give QEMU enough time to flush the virtual disk and UEFI NVRAM on exit.
    // Avoid SIGKILL during ordinary shutdown because it can interrupt pending writes.
    for (int i = 0; i < 100; ++i) {
        int status = 0;
        const pid_t result = waitpid(pid, &status, WNOHANG);
        if (result == pid || (result < 0 && errno == ECHILD)) return JNI_TRUE;
        if (kill(pid, 0) != 0 && errno == ESRCH) return JNI_TRUE;
        timespec delay{0, 100000000};
        nanosleep(&delay, nullptr);
    }
    kill(pid, SIGKILL);
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) { }
    return JNI_TRUE;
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
