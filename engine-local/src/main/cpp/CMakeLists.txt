cmake_minimum_required(VERSION 3.22.1)
project(aoyuon_engine LANGUAGES CXX)

get_filename_component(MOBILE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../generated/node-mobile" ABSOLUTE)
set(NODE_LIBRARY "${MOBILE_DIR}/bin/${ANDROID_ABI}/libnode.so")
if(NOT EXISTS "${NODE_LIBRARY}")
    message(FATAL_ERROR "Missing ${NODE_LIBRARY}. Run tools/prepare-node-mobile.sh first.")
endif()

add_library(node SHARED IMPORTED)
set_target_properties(node PROPERTIES IMPORTED_LOCATION "${NODE_LIBRARY}")
add_library(aoyuon_engine SHARED engine.cpp)
target_compile_features(aoyuon_engine PRIVATE cxx_std_20)
target_include_directories(aoyuon_engine SYSTEM PRIVATE "${MOBILE_DIR}/include/node")
target_link_libraries(aoyuon_engine PRIVATE node log)

set(DSH_ADDON_DIR "${MOBILE_DIR}/../dsh-android-addon")
set(DSH_ADDON_NATIVE "${DSH_ADDON_DIR}/upstream/packages/native")
if(NOT EXISTS "${DSH_ADDON_DIR}/sources.cmake")
    message(FATAL_ERROR "Missing DSH Android addon sources. Run tools/prepare-dsh-android-addon.sh first.")
endif()
include("${DSH_ADDON_DIR}/sources.cmake")
add_library(aoyuon_require_builtin SHARED ${DSH_ADDON_SOURCES})
target_compile_features(aoyuon_require_builtin PRIVATE cxx_std_20)
target_compile_definitions(aoyuon_require_builtin PRIVATE
    NAPI_VERSION=9 NODE_ADDON_API_DISABLE_CPP_EXCEPTIONS
    NARB_BACKEND=2 NARB_PRODUCT=1 HAVE_SQLITE=0 HAVE_AMARO=0)
target_compile_options(aoyuon_require_builtin PRIVATE -fno-exceptions -fvisibility=hidden)
target_include_directories(aoyuon_require_builtin SYSTEM PRIVATE
    "${MOBILE_DIR}/include/node" "${DSH_ADDON_DIR}/node_modules/node-addon-api")
target_link_libraries(aoyuon_require_builtin PRIVATE node dl)
