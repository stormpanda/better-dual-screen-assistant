cmake_minimum_required(VERSION 3.22.1)
project(bdsa_helper LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_executable(bdsa_helper
    bdsa_helper_main.cpp
)

set_target_properties(bdsa_helper PROPERTIES
    OUTPUT_NAME "bdsa_helper"
    PREFIX "lib"
    SUFFIX ".so"
)

target_compile_options(bdsa_helper PRIVATE
    -O2
    -Wall
    -Wextra
    -Werror=return-type
    -fPIE
)

target_link_options(bdsa_helper PRIVATE
    -pie
)

find_library(log-lib log)

target_link_libraries(bdsa_helper PRIVATE
    ${log-lib}
)
