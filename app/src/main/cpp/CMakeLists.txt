cmake_minimum_required(VERSION 3.22.1)
project(mixmaster_audio LANGUAGES CXX)

add_library(mixmaster_audio SHARED
    mixmaster_audio.cpp
)

find_package(oboe REQUIRED CONFIG)

target_compile_features(mixmaster_audio PRIVATE cxx_std_17)
target_compile_options(mixmaster_audio PRIVATE -Wall -Wextra -Werror=return-type)
target_link_libraries(mixmaster_audio PRIVATE oboe::oboe log)
