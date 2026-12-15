# Element Call

<!--- TOC -->

* [Overview](#overview)
* [Setting a custom base URL](#setting-a-custom-base-url)
* [Why the application does not add the room path itself](#why-the-application-does-not-add-the-room-path-itself)
* [Where the value is read](#where-the-value-is-read)
* [Typography and Persian localisation](#typography-and-persian-localisation)

<!--- END -->

## Overview

Element X embeds a copy of [Element Call](https://github.com/element-hq/element-call) in the
application assets and loads it from
`https://appassets.androidplatform.net/element-call/index.html`. Calls therefore work out of the box
with no extra deployment, and the embedded copy is the one every user gets.

Developers can point the application at another Element Call deployment instead — a local
development server, a staging deployment, or a self-hosted one — with the **Element Call base URL**
developer option.

## Setting a custom base URL

The option lives in *Settings* → *Developer options* → *Element Call*, under "Element Call base
URL". On a release build the *Developer options* entry is hidden until the version number at the
bottom of *Settings* is tapped seven times. Leaving the field empty restores the embedded copy.

The value is used verbatim as the widget base URL, so it must be the URL of the page that joins a
room, not the URL of the deployment root. For the public deployments that means:

| Deployment | Value to enter |
|---|---|
| `call.element.io` | `https://call.element.io/room` |
| `call.element.dev` | `https://call.element.dev/room` |

Entering `https://call.element.io` without the `/room` suffix loads the Element Call lobby rather
than the room, so the call is never joined.

## Why the application does not add the room path itself

The path that joins a room is a property of the deployment, not of Element Call. Unpacking the
Element Call release tarball behind a reverse proxy can put it at any path — `https://call.foo.tld`,
`https://call.foo.tld/some/path/somewhere` — and a proxy that already maps a subdomain onto
`https://1.2.3.4/room` would end up with the suffix twice. The application passes the value through
unchanged so that every one of those deployments can be reached.

## Where the value is read

`AppDeveloperSettingsView` renders the field and sends
`AppDeveloperSettingsEvent.SetCustomElementCallBaseUrl`, which `DefaultAppPreferencesStore` persists.
`DefaultCallWidgetProvider.getWidget` reads it back and falls back to the embedded copy when it is
unset.

## Typography and Persian localisation

Both `apPoopak` and `apHoopoe` use the same call modules. The experimental **Native calls** flag
selects the native path. With the flag off, the app opens the Embedded widget.

- The Gradle version catalogue pins Embedded as `element_call_embedded`. Its web view serves the
  existing Compound font resources and applies the current font to the call's CSS typography tokens. A preference change
  updates the current page without reloading the call. For custom deployments this works on the
  configured HTTPS origin when the page's style and font policies permit it.
- The Embedded AAR stores Persian as an inline i18next JSON data URL in its entry script. The app
  transforms each variant’s merged assets after the brand logo overlay. It checks the entry path
  and requires exactly one original Persian payload from the resolved AAR. It replaces only that
  payload in the merged script, preserving the brand logo and the original asset path.
  APK and bundle branding checks compare the packaged script against the branded overlay with
  the same Persian payload applied.
  The catalogue lives at `features/call/impl/src/main/element-call/fa.json`. A custom deployment
  supplies its own catalogue and receives the app language through the widget URL.
- Native uses the `element-call-android` 0.1.2 BOM. The full-screen host and minimized bar use the
  app's Compose typography. Persian strings live at
  `features/callnative/impl/src/main/res/values-fa/element_call.xml` and use the defaults from
  the resolved `element-call` and `element-call-ui` AARs. On API 28–32 the full-screen Compose host
  supplies the app locale. The dependency's notification and system PiP action labels can follow
  the device locale on those versions.

When upgrading Embedded, compare upstream `locales/en/app.json` and
`locales/fa/app.json` with the packaged catalogues. Keep interpolation variables, tag nesting,
and plural variants. Update the Persian catalogue and expected payload digest in
`tools/localization/element_call_resources.py` if the override is still required. Recheck the
entry script format and the web typography tokens. For a Native upgrade, compare the new AAR
defaults with the Persian XML, including numbered format arguments. The variant Persian
verification task checks both catalogues against the resolved dependencies.
