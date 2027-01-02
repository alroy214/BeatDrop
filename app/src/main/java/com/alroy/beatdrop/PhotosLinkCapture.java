package com.alroy.beatdrop;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One captured Google Photos share link (issue #93, slice 2 fallback).
 *
 * <p>Driving Photos' internal envelope/link-sharing tasks directly is
 * not provable from static analysis alone: the envelope-creation
 * parameter object is a large Parcelable whose collection/media-list
 * contents, account binding and task-framework execution semantics can
 * only be established on a device. Until that evidence exists, slice 2
 * captures the link Photos itself produces in its normal share flow:
 * the internal {@code LinkShare(shortUrl=..., envelopeLocalId=...,
 * isNewLinkShare=...)} result, or the link Uri placed in share intent
 * extras. The envelope local id is never retained, and the link itself
 * is never logged.
 */
public record PhotosLinkCapture(String shortUrl, boolean isNewLinkShare) {

    public static final String LINK_SHARE_TO_STRING_ANCHOR = "LinkShare(shortUrl=";

    private static final Pattern LINK_IN_TEXT = Pattern.compile(
            "https://photos\\.app\\.goo\\.gl/[A-Za-z0-9_-]+"
                    + "|https://photos\\.google\\.com/share/[A-Za-z0-9_-]+"
                    + "(\\?key=[A-Za-z0-9_-]+)?");

    /** Parse defensively; any deviation from the anchored format yields empty. */
    public static Optional<PhotosLinkCapture> parseLinkShare(String toString) {
        if (toString == null) return Optional.empty();
        // Photos 7.67 constructor capture passes the raw shortUrl.
        if (toString.startsWith("https://")) {
            try {
                return Optional.of(new PhotosLinkCapture(
                        PhotosLink.validate(toString.trim()), Boolean.TRUE));
            } catch (IllegalArgumentException invalid) {
                return Optional.empty();
            }
        }
        if (!toString.startsWith(LINK_SHARE_TO_STRING_ANCHOR)) {
            return Optional.empty();
        }
        int envelopeAt = toString.indexOf(", envelopeLocalId=");
        if (envelopeAt < 0) return Optional.empty();
        String shortUrl = toString.substring(
                LINK_SHARE_TO_STRING_ANCHOR.length(), envelopeAt).trim();
        Boolean isNew = null;
        String marker = ", isNewLinkShare=";
        int at = toString.indexOf(marker, envelopeAt);
        if (at >= 0) {
            String tail = toString.substring(at + marker.length());
            if (tail.startsWith("true")) isNew = Boolean.TRUE;
            else if (tail.startsWith("false")) isNew = Boolean.FALSE;
        }
        if (isNew == null) return Optional.empty();
        try {
            return Optional.of(new PhotosLinkCapture(
                    PhotosLink.validate(shortUrl), isNew));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /**
     * Extract exactly one Photos share link from share-intent text.
     * Zero or multiple distinct links is ambiguity: yield empty.
     */
    public static Optional<PhotosLinkCapture> fromShareText(String text) {
        if (text == null || text.length() > 8192) return Optional.empty();
        Matcher matcher = LINK_IN_TEXT.matcher(text);
        String found = null;
        while (matcher.find()) {
            String candidate = matcher.group();
            if (found == null) found = candidate;
            else if (!found.equals(candidate)) return Optional.empty();
        }
        if (found == null) return Optional.empty();
        try {
            return Optional.of(new PhotosLinkCapture(PhotosLink.validate(found), false));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /** Single log line; contains neither the link nor any identifier. */
    public String logLine() {
        return "BeatDrop Photos link captured isNewLinkShare=" + isNewLinkShare;
    }
}
