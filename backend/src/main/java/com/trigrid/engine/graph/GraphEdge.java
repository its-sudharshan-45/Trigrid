package com.trigrid.engine.graph;

/** One directed runtime edge in declaration order. */
public record GraphEdge(String target, String sourceHandle) {}
