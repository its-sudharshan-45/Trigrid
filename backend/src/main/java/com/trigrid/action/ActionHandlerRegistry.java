package com.trigrid.action;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Registry mapping node types (e.g. {@code ACTION_SEND_EMAIL}) to their {@link ActionHandler}.
 */
@Component
public class ActionHandlerRegistry {

    private final Map<String, ActionHandler> handlers;

    public ActionHandlerRegistry(List<ActionHandler> handlerList) {
        this.handlers = handlerList.stream()
                .collect(Collectors.toUnmodifiableMap(ActionHandler::type, Function.identity()));
    }

    public Optional<ActionHandler> find(String type) {
        return Optional.ofNullable(handlers.get(type));
    }
}

