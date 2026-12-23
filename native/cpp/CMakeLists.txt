cmake_minimum_required(VERSION 3.22)
project(gen C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(TRIPLE_arm64-v8a aarch64-linux-android)
set(TRIPLE_armeabi-v7a armv7-linux-androideabi)
set(TRIPLE_x86 i686-linux-android)
set(TRIPLE_x86_64 x86_64-linux-android)
set(GENCORE ${CMAKE_CURRENT_SOURCE_DIR}/../rust/target/${TRIPLE_${ANDROID_ABI}}/release/libgencore.a)
if(NOT EXISTS ${GENCORE})
  message(FATAL_ERROR "Rust core missing: ${GENCORE}\nRun ./gradlew :app:buildRust (needs cargo and the Android targets).")
endif()

# QuickJS-ng (MIT) runs Nuvio's plugins. Fetched once per build folder, checked against its hash.
include(FetchContent)
FetchContent_Declare(quickjs
  URL https://codeload.github.com/quickjs-ng/quickjs/tar.gz/refs/tags/v0.18.0
  DOWNLOAD_NAME quickjs-0.18.0.tar.gz
  URL_HASH SHA256=28bcd89aa3683fd2a946537e5ce3f11cc46b5cbf3383c7561aaef3df5ff9f1dd
  SOURCE_SUBDIR none)
FetchContent_MakeAvailable(quickjs)
set(QJS ${quickjs_SOURCE_DIR})
# On its own, because fast-math would break JavaScript's NaN.
add_library(qjs STATIC ${QJS}/quickjs.c ${QJS}/dtoa.c ${QJS}/libregexp.c ${QJS}/libunicode.c)
target_compile_definitions(qjs PRIVATE _GNU_SOURCE)
target_compile_options(qjs PRIVATE -O2 -w -fvisibility=hidden)
target_include_directories(qjs PUBLIC ${QJS})

add_library(gen SHARED bridge.cpp glass.cpp frost.cpp script.cpp)
target_compile_options(gen PRIVATE -Wall -Wextra -O3 -ffast-math -fvisibility=hidden)
target_link_options(gen PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
target_link_libraries(gen PRIVATE qjs ${GENCORE} jnigraphics log dl)
