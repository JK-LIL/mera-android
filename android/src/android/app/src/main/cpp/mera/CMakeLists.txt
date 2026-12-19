# SPDX-License-Identifier: GPL-3.0-or-later
add_library(mera_engine SHARED jni.cpp camera.cpp renderer.cpp simulation.cpp)
# Optimize the solver in both build types and keep IEEE floating-point behavior.
set_target_properties(mera_engine PROPERTIES CXX_STANDARD 20 CXX_STANDARD_REQUIRED YES CXX_EXTENSIONS NO)
target_compile_options(mera_engine PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
target_link_libraries(mera_engine PRIVATE GLESv3 jnigraphics log)
