#include <android/log.h>
#include <jni.h>
#include <node.h>
#include <unistd.h>

#include <atomic>
#include <cstdio>
#include <cstring>
#include <string>
#include <thread>
#include <vector>

namespace {
constexpr const char* kTag = "AoyuonEngine";
std::atomic<bool> started{false};

void logOutput(int reader) {
    FILE* stream = fdopen(reader, "r");
    if (!stream) {
        close(reader);
        return;
    }
    char line[2048];
    while (fgets(line, sizeof(line), stream)) {
        line[strcspn(line, "\n")] = '\0';
        __android_log_write(ANDROID_LOG_INFO, kTag, line);
    }
    fclose(stream);
}
}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_io_aoyuon_dsh_engine_EngineActivity_startNode(JNIEnv* env, jclass, jstring source, jstring state,
                                                    jstring nativeDir, jint readyFd, jint modelPort, jstring modelNonce) {
    const char* path = env->GetStringUTFChars(source, nullptr);
    if (!path) return 1;
    const std::string entry(path);
    env->ReleaseStringUTFChars(source, path);
    const char* statePath = env->GetStringUTFChars(state, nullptr);
    if (!statePath) return 1;
    const std::string stateDir(statePath);
    env->ReleaseStringUTFChars(state, statePath);
    const char* nativePath = env->GetStringUTFChars(nativeDir, nullptr);
    if (!nativePath) return 1;
    const std::string libraryDir(nativePath);
    env->ReleaseStringUTFChars(nativeDir, nativePath);
    const char* nonce = env->GetStringUTFChars(modelNonce, nullptr);
    if (!nonce) return 1;
    const std::string handoffNonce(nonce);
    env->ReleaseStringUTFChars(modelNonce, nonce);
    if (started.exchange(true)) return 1;

    int output[2];
    if (pipe(output) != 0) return 1;
    std::thread(logOutput, output[0]).detach();
    const bool redirected = dup2(output[1], STDOUT_FILENO) >= 0 && dup2(output[1], STDERR_FILENO) >= 0;
    close(output[1]);
    if (!redirected) return 1;
    setvbuf(stdout, nullptr, _IOLBF, 0);

    // libuv's process-title support expects all arguments in one writable buffer.
    std::vector<char> arguments;
    constexpr char name[] = "node";
    arguments.insert(arguments.end(), name, name + sizeof(name));
    arguments.insert(arguments.end(), entry.c_str(), entry.c_str() + entry.size() + 1);
    const size_t stateOffset = arguments.size();
    arguments.insert(arguments.end(), stateDir.c_str(), stateDir.c_str() + stateDir.size() + 1);
    const size_t libraryOffset = arguments.size();
    arguments.insert(arguments.end(), libraryDir.c_str(), libraryDir.c_str() + libraryDir.size() + 1);
    const size_t readyOffset = arguments.size();
    const std::string ready = std::to_string(readyFd);
    arguments.insert(arguments.end(), ready.c_str(), ready.c_str() + ready.size() + 1);
    const size_t modelPortOffset = arguments.size();
    const std::string model = std::to_string(modelPort);
    arguments.insert(arguments.end(), model.c_str(), model.c_str() + model.size() + 1);
    const size_t modelNonceOffset = arguments.size();
    arguments.insert(arguments.end(), handoffNonce.c_str(), handoffNonce.c_str() + handoffNonce.size() + 1);
    char* argv[] = {arguments.data(), arguments.data() + sizeof(name), arguments.data() + stateOffset,
                    arguments.data() + libraryOffset, arguments.data() + readyOffset,
                    arguments.data() + modelPortOffset, arguments.data() + modelNonceOffset, nullptr};
    return node::Start(7, argv);
}
