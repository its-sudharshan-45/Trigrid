package com.trigrid.connector;

import java.util.List;

/** Phase 8: one operation a connector exposes as a workflow action. */
public record ConnectorOperation(
        String id,
        String label,
        String description,
        boolean readOnly,
        List<FieldDescriptor> fields) {

    public record FieldDescriptor(String name, String label, String kind, boolean required, String hint) {}

    public ConnectorOperation {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }
}
