# Vlog Cam

A small Android camera app that keeps recording while you use other apps.

- Records in the background (foreground service with a notification)
- Floating, draggable preview over other apps (can be hidden)
- Pick the microphone (USB / wireless receiver or phone mic), with a live level meter
- Warns you if the wireless mic is not the one being recorded, or if it disconnects
- Saves to Movies/VlogCam in your gallery

Every push builds the APK automatically. Download it from the **Releases** page.

# Thumbnail Maker

A second, separate app in the `thumbs` folder: makes 1280×720 YouTube thumbnails on the phone, offline, with a Windows XP look.

- Background: a picture, a frame from a video, one color or two colors
- Blur, darken and color tint for the background; the text stays sharp
- Text you drag, pinch and turn, with 12 fonts plus your own, outline and drop shadow
- Preview at the small sizes people see, with the video length on top
- Undo and redo, and it remembers your work when you close it
- Saves a JPEG under 2 MB to Pictures/Thumbnails

The bundled fonts are free to share; their licences are in `thumbs/src/main/assets`.

Tests: `gradle :thumbs:testDebugUnitTest`. Add `-Pshots=/some/folder` to also get pictures of every screen.
