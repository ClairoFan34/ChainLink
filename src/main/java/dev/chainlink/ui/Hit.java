package dev.chainlink.ui;

/** A part of a screen that can be clicked, as last drawn. */
public record Hit(int x, int y, int w, int h, Runnable action) {}
