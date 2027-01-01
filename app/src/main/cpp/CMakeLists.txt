cmake_minimum_required(VERSION 3.22.1)
project(windroid_cpp)

add_library(
    win_cpp
    SHARED
    native-lib.cpp
    qemu-launcher.cpp
)

target_compile_features(win_cpp PRIVATE cxx_std_17)

find_library(android_log_lib log)

target_link_libraries(
    win_cpp
    ${android_log_lib}
<<<<<<< HEAD
<<<<<<< HEAD
<<<<<<< HEAD
)
=======
)
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
)
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
)
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
