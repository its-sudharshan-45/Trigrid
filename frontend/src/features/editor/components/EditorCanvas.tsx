import { useCallback, useState } from 'react';
import type { DragEvent } from 'react';
import {
  Background,
  BackgroundVariant,
  Controls,
  MiniMap,
  ReactFlow,
  ReactFlowProvider,
  useReactFlow,
} from '@xyflow/react';
import type { IsValidConnection } from '@xyflow/react';
import { useEditorStore } from '../../../stores/editorStore';
import { findPaletteItem, NODE_DRAG_MIME } from '../constants/nodePalette';
import type { EditorEdge } from '../types/editorEdge';
import { canConnect } from '../utils/connectionRules';
import { EDITOR_NODE_TYPES } from './nodes/nodeTypes';
import '@xyflow/react/dist/style.css';

const DEFAULT_VIEWPORT = { x: 0, y: 0, zoom: 1 };
const MIN_ZOOM = 0.25;
const MAX_ZOOM = 2;
const SNAP_GRID: [number, number] = [16, 16];

function EditorFlow() {
  const nodes = useEditorStore((state) => state.nodes);
  const edges = useEditorStore((state) => state.edges);
  const addNode = useEditorStore((state) => state.addNode);
  const onNodesChange = useEditorStore((state) => state.onNodesChange);
  const onEdgesChange = useEditorStore((state) => state.onEdgesChange);
  const onConnect = useEditorStore((state) => state.onConnect);
  const { screenToFlowPosition } = useReactFlow();
  const [isDragOver, setIsDragOver] = useState(false);
  const isValidConnection: IsValidConnection<EditorEdge> = useCallback(
    (connection) => canConnect(connection, nodes, edges),
    [edges, nodes],
  );

  function handleDragOver(event: DragEvent<HTMLDivElement>) {
    event.preventDefault();
    event.dataTransfer.dropEffect = 'copy';
    setIsDragOver(true);
  }

  function handleDragLeave(event: DragEvent<HTMLDivElement>) {
    const nextTarget = event.relatedTarget;
    if (nextTarget instanceof Node && event.currentTarget.contains(nextTarget)) {
      return;
    }
    setIsDragOver(false);
  }

  function handleDrop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault();
    setIsDragOver(false);

    const nodeType = event.dataTransfer.getData(NODE_DRAG_MIME);
    const paletteItem = findPaletteItem(nodeType);
    if (paletteItem === undefined) {
      return;
    }

    const position = screenToFlowPosition({ x: event.clientX, y: event.clientY });
    addNode({
      type: paletteItem.type,
      label: paletteItem.label,
      position,
    });
  }

  return (
    <div
      className="relative h-full min-h-[420px] w-full overflow-hidden bg-slate-950 lg:min-h-0"
      onDragOver={handleDragOver}
      onDragLeave={handleDragLeave}
      onDrop={handleDrop}
    >
      <ReactFlow
        aria-label="Workflow canvas"
        nodes={nodes}
        edges={edges}
        nodeTypes={EDITOR_NODE_TYPES}
        onNodesChange={onNodesChange}
        onEdgesChange={onEdgesChange}
        onConnect={onConnect}
        isValidConnection={isValidConnection}
        colorMode="dark"
        defaultViewport={DEFAULT_VIEWPORT}
        minZoom={MIN_ZOOM}
        maxZoom={MAX_ZOOM}
        panOnDrag
        zoomOnScroll
        zoomOnPinch
        snapToGrid
        snapGrid={SNAP_GRID}
        defaultEdgeOptions={{ type: 'smoothstep' }}
      >
        <Background
          variant={BackgroundVariant.Dots}
          gap={24}
          size={1.5}
          color="#334155"
          bgColor="#020617"
        />
        <Controls
          position="bottom-left"
          showInteractive={false}
          aria-label="Canvas controls"
        />
        <MiniMap
          position="bottom-right"
          pannable
          zoomable
          ariaLabel="Workflow minimap"
          bgColor="#0f172a"
          maskColor="rgba(2, 6, 23, 0.72)"
          nodeColor="#22d3ee"
          nodeStrokeColor="#0e7490"
        />
      </ReactFlow>

      {isDragOver ? (
        <div
          aria-hidden="true"
          className="pointer-events-none absolute inset-2 z-10 rounded-xl border-2 border-dashed border-cyan-400/60 bg-cyan-400/5"
        />
      ) : null}

      {nodes.length === 0 ? (
        <div className="pointer-events-none absolute inset-0 flex items-center justify-center p-6">
          <div className="max-w-sm rounded-2xl border border-dashed border-slate-700 bg-slate-900/85 px-5 py-4 text-center shadow-xl backdrop-blur">
            <p className="text-sm font-semibold text-white">Empty canvas</p>
            <p className="mt-1 text-xs leading-relaxed text-slate-400">
              Drag a block from the palette to add your first node.
            </p>
          </div>
        </div>
      ) : null}
    </div>
  );
}

export function EditorCanvas() {
  return (
    <ReactFlowProvider>
      <EditorFlow />
    </ReactFlowProvider>
  );
}
