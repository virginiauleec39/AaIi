# Platform entry points, resource packaging and application composition.
set(SDL_APP_SOURCES native/launcher/psb_key_dialog.cpp native/launcher/game_config.cpp native/compatibility/games/known_game.cpp
    native/launcher/archive_launch_fallback.cpp
    native/io/save_directory.cpp
    native/compatibility/games/compatibility_profiles.cpp apps/launcher/main.cpp "${LEGACY_HEAP_SDK}"
    native/platform/sdl/game_font_aliases.cpp
    native/platform/sdl/opentype_font.cpp
    native/platform/sdl/custom_font.cpp
    native/launcher/runtime_session.cpp)
if(ANDROID)
    add_library(studysteady_sdl SHARED ${SDL_APP_SOURCES} native/platform/android/android_game_files.cpp)
    set_target_properties(studysteady_sdl PROPERTIES OUTPUT_NAME main)
endif()
target_link_libraries(studysteady_sdl PRIVATE legacy_objects legacy_foundation gls4_sdl motion_apk_runtime freetype z)
entis_attach_cotopha_diagnostics(studysteady_sdl)
