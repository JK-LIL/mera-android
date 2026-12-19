# SPDX-License-Identifier: GPL-3.0-or-later
add_library(mera_engine SHARED jni.cpp camera.cpp renderer.cpp simulation.cpp)
# The distributed APK is a debug build. Optimize the simulation there too, while
# keeping symbols and preserving IEEE floating-point behavior for the solver.
set_target_properties(mera_engine PROPERTIES CXX_STANDARD 20 CXX_STANDARD_REQUIRED YES CXX_EXTENSIONS NO)
target_compile_options(mera_engine PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
target_link_libraries(mera_engine PRIVATE GLESv3 jnigraphics log)
