# Default settings

The "All settings on" switch in first-run setup applies this file. It is packed into the app at build time.

One setting per line, `key: value`:

- `'on'` / `'off'` for switches
- `"text"`, `5` (whole number), `1024L` (long), `1.5f` (decimal)
- `'default'` leaves the app's own default
- Everything after `#` is only a note for you

**Adding a new feature? Add its key here too.**

ambient_background: 'on'  # on / off
ambient_corner: 'default'  # 0 / 1 / 2
ambient_light: 'on'  # on / off
ambient_light_speed: 'default'  # 0 (bahut dheere) / 1 / 2 / 3 / 4 (max)
ambient_light_spread: 'default'  # 0 (kam) / 1 / 2 (zyada)
amoled_theme: 'off'  # on / off
app_icon: 'default'
artwork_colors_whole_app: 'on'  # on / off
auto_load_queue: 'on'  # on / off
cache_enabled: 'on'  # on / off
caption_background: "SOLID"  # "NONE" / "TRANSLUCENT" / "SOLID"
caption_language_code: 'default'
caption_text_color: "YELLOW"  # "WHITE" / "YELLOW"
caption_text_size: 0.75f  # number
captions_enabled: 'off'  # on / off
color_palette: "sky"  # "electric" / "magenta" / "citrus" / "neon" / "lavender" / "mint" / "peach" / "sky" / "vintagefilm" / "dustyrose" / "sagesand" / "fadeddenim" / "oatlatte" / "sunbleached" / "terracotta" / "forest" / "mocha" / "autumn" / "crimson" / "indigo" / "deepteal" / "plum" / "emerald" / "ocean" / "rosegold" / "graphite" / "black" / "white"
compact_video_home: 'off'  # on / off
content_region: 'default'
cover_double_tap_seek: 'on'  # on / off
crossfade_auto: 'on'  # on / off
crossfade_duration: 15000  # number
crossfade_enabled: 'on'  # on / off
dark_mode: 'on'  # on / off
default_video_quality: 'default'  # "auto" / "144p" / "240p" / "360p" / "480p" / "720p" / "1080p"
discord_presence: 'default'
download_music_lyrics: 'on'  # on / off
download_music_quality: 'default'  # "high" / "normal" / "low"
download_video_quality: 'default'  # "auto" / "144p" / "240p" / "360p" / "480p" / "720p" / "1080p"
draw_beside_cutout: 'on'  # on / off
editorial_one_row: 'on'  # on / off
excluded_folders: 'default'
fast_subscription_feed: 'on'  # on / off
glass_enabled: 'off'  # on / off
glass_everywhere: 'on'  # on / off
glass_settings: 'on'  # on / off
glass_tabs: 'on'  # on / off
haptics_level: 'default'  # "OFF" / "SUBTLE" / "BALANCED" / "EXPRESSIVE"
hide_watched_in_feed: 'off'  # on / off
high_performance_mode: 'off'  # on / off
home_hidden_sections: ""  # text
home_mode_toggle_enabled: 'on'  # on / off
home_style: "spotlight"  # "classic" / "spotlight" / "spotify" / "apple_music" / "mosaic" / "minimal"
home_top_bar_always_downloads: 'on'  # on / off
home_top_bar_greeting: 'on'  # on / off
inline_preview_limit_5s: 'on'  # on / off
inline_previews: 'on'  # on / off
library_hidden_tabs: ""  # text
library_playlist_order: 'default'
live_download_updates: 'on'  # on / off
live_playback_updates: 'off'  # on / off
load_local_songs: 'off'  # on / off
local_only_mode: 'off'  # on / off
lyrics_allow_plain_text: 'on'  # on / off
lyrics_centered: 'off'  # on / off
lyrics_disabled_providers: 'default'
lyrics_look_blur: 'on'  # on / off
lyrics_look_depth_scale: 'on'  # on / off
lyrics_look_dim: "soft"  # "soft" / "medium" / "strong"
lyrics_look_duet_sides: 'on'  # on / off
lyrics_look_font: "inter"  # "inter" / "montserrat" / "system" / "rounded" / "serif"
lyrics_look_glow: 'on'  # on / off
lyrics_look_highlight: "accent"  # "plain" / "accent"
lyrics_look_interlude_dots: 'on'  # on / off
lyrics_look_rest: "third"  # "high" / "third" / "centre"
lyrics_look_scroll: "smooth"  # "cascade" / "smooth" / "instant"
lyrics_look_size: "large"  # "small" / "medium" / "large" / "huge"
lyrics_look_spacing: "normal"  # "tight" / "normal" / "airy"
lyrics_look_uppercase: 'off'  # on / off
lyrics_look_weight: "heavy"  # "medium" / "semibold" / "bold" / "heavy"
lyrics_look_word_motion: 'on'  # on / off
lyrics_prefer_synced: 'on'  # on / off
lyrics_provider_order: 'default'
lyrics_remote_enabled: 'on'  # on / off
lyrics_romanized: 'on'  # on / off
manual_scan_enabled: 'default'
max_cache_size_mb: 1024L  # number
mini_player_background: "glass"  # "follow_theme" / "transparent" / "glass" / "blur" / "gradient" / "pure_black"
mini_player_buttons: "previous,play_pause,next"  # comma se jodo: previous, play_pause, next, like, shuffle, repeat, close
mini_player_color: "accent"  # "accent" / "neutral"
mini_player_cover_motion: "spin_morph"  # "spin_morph" / "spin" / "morph" / "still"
mini_player_cover_tap: "play_pause"  # "play_pause" / "open"
mini_player_long_press: "options"  # "nothing" / "options" / "like"
mini_player_progress: 'default'  # "both" / "fill" / "outline"
mini_player_second_line: "time_left"  # "artist" / "album" / "time_left"
mini_player_shrink: "scroll"  # "scroll" / "never" / "always"
mini_player_swipe_dismiss: 'on'  # on / off
mini_player_swipe_skip: 'on'  # on / off
motion_artwork: 'on'  # on / off
motion_artwork_quality: 'default'  # "SAVER" / "BALANCED"
motion_artwork_wifi_only: 'off'  # on / off
mp_auto_download_on_like: 'off'  # on / off
mp_auto_radio: 'on'  # on / off
mp_auto_skip_on_error: 'on'  # on / off
mp_auto_sleep: 'off'  # on / off
mp_auto_sleep_days: "daily"  # "daily" / "weekdays" / "weekends"
mp_auto_sleep_end: 6  # number
mp_auto_sleep_minutes: 30  # number
mp_auto_sleep_start: 22  # number
mp_autoplay: 'on'  # on / off
mp_block_screenshots: 'off'  # on / off
mp_keep_paused_on_song_change: 'off'  # on / off
mp_keep_screen_on: 'on'  # on / off
mp_loudness_level: "balanced"  # "loud" / "balanced" / "quiet"
mp_no_load_more_repeat_all: 'off'  # on / off
mp_pause_on_mute: 'on'  # on / off
mp_persistent_queue: 'on'  # on / off
mp_persistent_shuffle: 'on'  # on / off
mp_play_over_other_audio: 'on'  # on / off
mp_playlist_at_top: 'on'  # on / off
mp_prevent_duplicates: 'on'  # on / off
mp_remember_shuffle_repeat: 'on'  # on / off
mp_resume_on_bluetooth: 'on'  # on / off
mp_stop_on_task_clear: 'off'  # on / off
mp_varispeed: 'on'  # on / off
mp_video_canvas: 'on'  # on / off
mp_video_canvas_resolution: 360  # number
mp_video_canvas_wifi_only_v2: 'off'  # on / off
music_quality_mobile: 'default'  # "high" / "normal" / "low"
music_quality_wifi: 'default'  # "high" / "normal" / "low"
music_release_notifications_enabled: 'on'  # on / off
nav_bar_hides_on_scroll: 'on'  # on / off
nav_tab_labels: "auto"  # "auto" / "always" / "selected" / "never"
non_expressive_navigation_bar: 'off'  # on / off
normalize_volume: 'on'  # on / off
oem_fix_enabled: 'off'  # on / off
palette_style: "fruit_salad"  # "tonal_spot" / "vibrant" / "expressive" / "fruit_salad" / "monochrome"
pip_buttons: "videos"  # text
pitch_control_enabled: 'on'  # on / off
playback_pitch_semitones: 'default'
playback_preload_enabled: 'on'  # on / off
playback_repeat_mode: 'default'  # 0 (off) / 1 (ek gaana) / 2 (sab)
playback_shuffle: 'off'  # on / off
playback_speed: 1.0f  # number
player_artwork_colors: 'on'  # on / off
player_style: "POSTER"  # "CLASSIC" / "GESTURE" / "EDITORIAL" / "POSTER" / "BENTO" / "STICKER" / "MORPH" / "DIAL" / "HERO"
playlist_swipe_enabled: 'on'  # on / off
playlist_swipe_end_action: 'default'  # "off" / "remove" / "play" / "queue" / "options"
playlist_swipe_start_action: 'default'  # "off" / "remove" / "play" / "queue" / "options"
power_saver_mode: 'off'  # on / off
prefer_hdr_video: 'on'  # on / off
private_downloads: 'on'  # on / off
remember_video_brightness: 'on'  # on / off
report_verbose_logs: 'off'  # on / off
return_dislike: 'on'  # on / off
rotate_with_device: 'off'  # on / off
save_music_history: 'on'  # on / off
save_video_history: 'on'  # on / off
search_opens_keyboard: 'off'  # on / off
shorts_auto_advance: 'off'  # on / off
shorts_cache_enabled: 'on'  # on / off
shorts_enabled: 'on'  # on / off
shorts_hard_block: 'off'  # on / off
shorts_hidden_actions: 'default'
shorts_video_quality: 'default'  # "auto" / "144p" / "240p" / "360p" / "480p" / "720p" / "1080p"
show_recent_searches: 'on'  # on / off
show_related_videos: 'on'  # on / off
sleep_timer_end_of_track: 'off'  # on / off
spatial_distance_360: 0.0f  # number
spatial_mode: "normal"  # "normal" / "8d" / "360"
sponsorblock_actions: 'default'
sponsorblock_enabled: 'on'  # on / off
sponsorblock_min_duration: 'default'
sponsorblock_notice: 'on'  # on / off
sponsorblock_seekbar: 'on'  # on / off
spotlight_home: 'on'  # on / off
standby_dim_idle: 'on'  # on / off
standby_face: "clock"  # "now_playing" / "widgets" / "lyrics" / "clock"
standby_stack_0: "now_playing"  # "now_playing" / "clock" / "analog" / "lyrics" / "up_next" / "calendar"
standby_stack_1: "calendar"  # "now_playing" / "clock" / "analog" / "lyrics" / "up_next" / "calendar"
standby_suggest_charging: 'on'  # on / off
start_mode: "last"  # "last" / "music" / "video"
start_tab: "last"  # "last" / "home" / "search" / "library"
subscribe_target: 'default'  # "auto" / "local" / "youtube" / "both"
subscription_feed_order: 'default'
subscription_feed_period: 'default'
subscription_refresh_minutes: 'default'
subscription_source: 'default'  # "auto" / "local" / "youtube" / "both"
theme_mode_enum: 'default'  # "SYSTEM" / "LIGHT" / "DARK"
time_limit_budgets: 'default'
time_limit_enabled: 'off'  # on / off
timed_comments_enabled: 'on'  # on / off
ui_scale: 1.0f  # number
upload_notifications_enabled: 'off'  # on / off
video_autoplay: 'on'  # on / off
video_brightness: 'default'
video_cache_enabled: 'on'  # on / off
video_centre_buttons: "both"  # "skip" / "previous_next" / "both"
video_controls_hide_seconds: 4  # number
video_feed_explore: 'on'  # on / off
video_feed_hide_restricted: 'off'  # on / off
video_feed_hide_watched_home: 'off'  # on / off
video_feed_live: 'on'  # on / off
video_feed_posts: 'on'  # on / off
video_frame_interpolation: 'off'  # on / off
video_frame_interpolation_force: 'off'  # on / off
video_frame_interpolation_max_fps: 'default'
video_frame_interpolation_player_on: 'on'  # on / off
video_gesture_brightness: 'on'  # on / off
video_gesture_hold_speed: 'on'  # on / off
video_gesture_hold_speed_rate: 2.0f  # number
video_gesture_volume: 'on'  # on / off
video_home_destination_order: 'default'
video_home_shorts_decided: 'off'  # on / off
video_home_visible_destinations: 'default'
video_list_layout: 'default'
video_mode: 'on'  # on / off
video_playback_speed: 'default'
video_quality_mobile: 'default'  # "auto" / "144p" / "240p" / "360p" / "480p" / "720p" / "1080p"
video_quality_wifi: 'default'  # "auto" / "144p" / "240p" / "360p" / "480p" / "720p" / "1080p"
video_recommendations_enabled: 'on'  # on / off
video_repeat: 'off'  # on / off
video_shader_preset: "none"  # "none" / "vivid" / "clarity" / "film" / "noir" / "anime" / "neon" / "dream" / "vintage" / "vhs" / "crt" / "pixel" / "comic" / "sketch" / "night_vision" / "custom"
video_shaders_brightness: 0.0f  # number
video_shaders_contrast: 1.0f  # number
video_shaders_enabled: 'on'  # on / off
video_shaders_saturation: 1.0f  # number
video_shaders_sharpness: 0.0f  # number
video_show_captions: 'on'  # on / off
video_show_fullscreen: 'on'  # on / off
video_show_pip_button: 'off'  # on / off
video_show_screen_lock: 'on'  # on / off
video_show_speed_shortcut: 'off'  # on / off
video_skip_seconds: 5  # number
video_time_display: "elapsed_total"  # "elapsed_total" / "elapsed_remaining"
waveform_seek_bar: 'off'  # on / off
