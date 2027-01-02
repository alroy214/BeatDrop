# BeatDrop website

The canonical public product site is [beatdrop.web.app](https://beatdrop.web.app).
This folder contains the editable source of the currently deployed product site:
`public/` is the static document root and `firebase.json` targets only the
`beatdrop` Hosting site in Firebase project `beatdrop-qr`.
This initial import reproduces the deployed 2027-01-02 QR branding revision.

## Development

Make website changes in this folder as part of the BeatDrop development branch.
Review the HTML, CSS, JavaScript and Hosting routes together. Test links, mobile
layout, the canonical `/qr/<token>` route and the compatibility `/v/<token>`
route without reading or using any real user's private token or submitting contact
information. Run syntax checks on the JavaScript before review.

The previous `beatdrop-qr.web.app` receiver remains valid for old QR codes and is
not deployed by this directory. The public receiver obtains its Firebase
configuration at runtime; never commit credentials, service-account keys, private
tokens, test contacts or live user data. Do not change Firestore or Authentication
permissions as part of this Hosting-only import.

## Release

This source import does not deploy either site or create a new publishing workflow.
A future reviewed deployment must bind only the existing `beatdrop-qr` project
and `beatdrop` Hosting site; verify the exact target and check the existing
approved publishing route before changing it. Preview and live deployment are
separate. Establish one reviewed source-to-Hosting route from this folder, not
parallel copies or extra pipelines. Do not publish Android builds because
of website-only edits, and do not use GitHub Pages as the live site.
