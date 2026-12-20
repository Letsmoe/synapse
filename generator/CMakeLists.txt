cmake_minimum_required(VERSION 3.21)
project(synapse_generator LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# No third-party dependencies, so the library builds unchanged for Android (NDK) and iOS.
file(GLOB_RECURSE GENERATOR_SOURCES CONFIGURE_DEPENDS src/*.cpp)
add_library(synapse_generator STATIC ${GENERATOR_SOURCES})
set_target_properties(synapse_generator PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_include_directories(synapse_generator PUBLIC include PRIVATE src)
# JavaScript never fuses a multiply and an add. A fused one rounds differently,
# and a clearance landing exactly on zero then places a note differently from
# the web generator, so contraction stays off on every platform.
target_compile_options(synapse_generator PRIVATE $<$<CXX_COMPILER_ID:Clang,AppleClang,GNU>:-ffp-contract=off>)

option(SYNAPSE_GENERATOR_BUILD_TESTS "Build the generator test executables" ${PROJECT_IS_TOP_LEVEL})

if(SYNAPSE_GENERATOR_BUILD_TESTS)
    enable_testing()
    add_executable(chartSmoke tests/chartSmoke.cpp)
    target_link_libraries(chartSmoke PRIVATE synapse_generator)
    add_test(NAME chartSmoke COMMAND chartSmoke)

    add_executable(capiSmoke tests/capiSmoke.cpp)
    target_link_libraries(capiSmoke PRIVATE synapse_generator)
    add_test(NAME capiSmoke COMMAND capiSmoke)

    add_executable(beatGridAccuracy tests/beatGridAccuracy.cpp)
    target_link_libraries(beatGridAccuracy PRIVATE synapse_generator)
    add_test(NAME beatGridAccuracy COMMAND beatGridAccuracy)
endif()
