export type NodeValidationError = {
  code: string | null;
  message: string;
};

export type NodeErrorsByNodeId = Record<string, NodeValidationError[]>;
