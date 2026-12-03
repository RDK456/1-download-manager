# Browser store listing

Text to paste into the Chrome Web Store and Firefox Add-ons forms. Read it before you
submit: you are the one vouching for it. See [PUBLISHING.md](PUBLISHING.md).

## Name

Open Download Manager

## Short description

Send downloads, videos and media streams from your browser to the Open Download Manager app.

## Long description

Hands your browser's downloads to the Open Download Manager app on the same computer.

- Catches downloads the browser starts. If the app refuses or cannot be reached, the
  browser downloads the file as usual.
- Adds a download button to video players.
- Lists the audio, video and streams a page has loaded.
- Adds "Download with 1DM" to the right-click menu.
- Can be switched off for any site.

The Windows app is required and is free: https://github.com/RDK456/open-download-manager

## Single purpose

Passing downloads and media links from the browser to the user's local download manager.

## Why each permission is needed

| Permission | Reason |
| --- | --- |
| `storage` | Keeps the app's port, the pairing code, the capture switch and the excluded sites. |
| `downloads` | Sees a download the browser starts, pauses it, and removes it once the app has it. |
| `downloads.ui` (Chrome) | Hides the browser's download bubble while a download is handed over. |
| `cookies` | Reads the cookies for the file being sent, so files behind a sign-in still download. |
| `contextMenus` | The "Download with 1DM" right-click entries. |
| `webRequest` | Reads response headers to recognise files and media streams. |
| `webRequestBlocking` (Firefox) | Stops the browser's own copy once the app has accepted the file. |
| All sites | Downloads and videos can be on any site. |

No remote code is loaded. All code is in the package.

## Privacy statement

The extension has no server and no analytics. It sends the link, the page it came from,
the file name and that link's cookies to the Open Download Manager app on the same computer
(`127.0.0.1`), and nowhere else. It does this when a download is captured or you choose to
send one. The list of media found on a tab stays in the browser's session storage and is
cleared when the browser closes. The port, pairing code and your choices are stored in the
browser's local extension storage and are deleted when you remove the extension.

## Pictures

`docs/screenshots/chrome-extension.png`, plus the 128 px icon in the extension folder.
Chrome asks for 1280x800 or 640x400, so resize or retake the screenshot to that size.
