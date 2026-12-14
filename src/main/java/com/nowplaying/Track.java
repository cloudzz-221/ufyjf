package com.nowplaying;

/** A song shown in the queue or in search results. */
public record Track(String uri, String name, String artist, String artUrl) {}
