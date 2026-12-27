package com.trigrid.connector.dto;

import com.trigrid.connector.ConnectorOperation;
import java.util.List;

public record ConnectorOperationResponse(
        String id, String label, String description, boolean readOnly,
        List<FieldResponse> fields) {

    public record FieldResponse(String name, String label, String kind, boolean required, String hint) {}

    public static ConnectorOperationResponse from(ConnectorOperation op) {
        return new ConnectorOperationResponse(op.id(), op.label(), op.description(), op.readOnly(),
                op.fields().stream().map(f -> new FieldResponse(f.name(), f.label(), f.kind(), f.required(), f.hint())).toList());
    }
}
