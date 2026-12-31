/*
 * Keeps Android's file descriptor sanitizer (fdsan) from aborting Wine processes.
 *
 * Wine's NtClose() can close a descriptor number that a FILE* in the same process owns. On other
 * systems that goes unnoticed. Since Android 11, bionic aborts the process by default:
 *
 *   fdsan: attempted to close file descriptor 678, expected to be unowned, actually owned by FILE* 0x...
 *
 * In World of Warcraft this is a race that closes the game a few seconds after its window appears.
 *
 * WARN_ONCE still logs the first bad close with a backtrace, then carries on. This does not fix the
 * bad close itself, which has to happen in Wine. The level is per process and is reset by exec, so
 * the library is preloaded into every Wine process.
 *
 * Build (NDK r27, API 29):
 *   aarch64-linux-android29-clang -shared -fPIC -O2 -Wall -Wextra -fvisibility=hidden \
 *     -Wl,-soname,libwine_fdsan.so -Wl,-z,max-page-size=16384 -Wl,--build-id=none -s \
 *     -o app/src/main/jniLibs/arm64-v8a/libwine_fdsan.so app/src/main/cpp/wine_fdsan.c
 */

#include <android/fdsan.h>

__attribute__((constructor))
static void relax_fdsan(void)
{
    /* Leave the level alone if it is already off or only warns, for example through debug.fdsan. */
    if (android_fdsan_get_error_level() == ANDROID_FDSAN_ERROR_LEVEL_FATAL)
        android_fdsan_set_error_level(ANDROID_FDSAN_ERROR_LEVEL_WARN_ONCE);
}
