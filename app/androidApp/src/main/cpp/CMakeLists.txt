cmake_minimum_required(VERSION 3.21)
project(synapse_native LANGUAGES CXX)

set(SYNAPSE_GENERATOR_BUILD_TESTS OFF CACHE BOOL "" FORCE)
add_subdirectory(
    ${CMAKE_CURRENT_LIST_DIR}/../../../../../generator
    ${CMAKE_CURRENT_BINARY_DIR}/generator)

add_library(synapse_native SHARED synapse_jni.cpp)
target_link_libraries(synapse_native PRIVATE synapse_generator log)
