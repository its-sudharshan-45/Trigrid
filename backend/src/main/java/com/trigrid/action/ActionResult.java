package com.trigrid.action;

import java.util.Map;

public record ActionResult(boolean waiting, Map<String, Object> output) {

    public static ActionResult success(Map<String, Object> output) {
        return new ActionResult(false, output);
    }

    public static ActionResult waiting(Map<String, Object> output) {
        return new ActionResult(true, output);
    }
}

