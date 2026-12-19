cmake_minimum_required(VERSION 3.20)
project(synapse_generator LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# No third-party dependencies, so the library builds unchanged for Android (NDK) and iOS.
file(GLOB_RECURSE GENERATOR_SOURCES CONFIGURE_DEPENDS src/*.cpp)
add_library(synapse_generator STATIC ${GENERATOR_SOURCES})
target_include_directories(synapse_generator PUBLIC include PRIVATE src)

enable_testing()
add_executable(chartSmoke tests/chartSmoke.cpp)
target_link_libraries(chartSmoke PRIVATE synapse_generator)
add_test(NAME chartSmoke COMMAND chartSmoke)
