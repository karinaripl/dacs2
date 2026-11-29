export type RelationKind = 'IDENTICAL_CONTENT' | 'SHARED_FRAGMENTS' | 'SHARED_IDENTIFIERS'
export type RelationFilter = 'ALL' | 'DOCUMENT_REFERENCE' | RelationKind
export type GraphEdgeKind = 'DOCUMENT_REFERENCE' | 'REFERENCE_SOURCE_UNKNOWN' | RelationKind
export type GraphNodeInput = { path: string }
export type GraphEvidence = { value: string; kind: string }
export type GraphEdgeInput = {
  fromPath: string; toPath: string; kind: GraphEdgeKind; directed: boolean
  sharedFragments: number; basis: string; algorithm: string; evidence: GraphEvidence[]
}
export type GraphEdge = GraphEdgeInput
export type GraphPoint = { x: number; y: number }
export type GraphView = { scale: number; x: number; y: number }
export type GraphLayout = { positions: Map<string, GraphPoint>; width: number; height: number }

export const GRAPH_NODE_WIDTH = 188
export const GRAPH_NODE_HEIGHT = 62

export function referenceRelationsVisible(filter: RelationFilter) {
  return filter === 'ALL' || filter === 'DOCUMENT_REFERENCE'
}

export function contentRelationsVisible(filter: RelationFilter) {
  return filter !== 'DOCUMENT_REFERENCE'
}

export function modeAfterRelationFilter(mode: string, filter: RelationFilter) {
  return mode === 'linked' && filter !== 'DOCUMENT_REFERENCE' ? 'graph' : mode
}

export function targetMissing(items: { path: string }[] | undefined, target: string, search: string, loading: boolean) {
  return Boolean(target && search === target && items && !loading && !items.some(item => item.path === target))
}

export function uniqueGraphEdges(edges: GraphEdgeInput[], knownPaths?: Set<string>): GraphEdge[] {
  const unique = new Map<string, GraphEdge>()
  for (const edge of edges) {
    if (edge.fromPath === edge.toPath || knownPaths && (!knownPaths.has(edge.fromPath) || !knownPaths.has(edge.toPath))) continue
    const fromPath = !edge.directed && edge.fromPath.localeCompare(edge.toPath) > 0 ? edge.toPath : edge.fromPath
    const toPath = !edge.directed && fromPath === edge.toPath ? edge.fromPath : edge.toPath
    const normalized = { ...edge, fromPath, toPath }
    const key = `${edge.kind}\u0000${fromPath}\u0000${toPath}`
    const previous = unique.get(key)
    if (!previous) {
      unique.set(key, normalized)
      continue
    }
    const evidence = new Map([...previous.evidence, ...edge.evidence].map(item => [`${item.kind}\u0000${item.value}`, item]))
    unique.set(key, { ...previous, sharedFragments: Math.max(previous.sharedFragments, edge.sharedFragments),
      evidence: [...evidence.values()] })
  }
  return [...unique.values()].sort((left, right) => left.kind.localeCompare(right.kind)
    || left.fromPath.localeCompare(right.fromPath) || left.toPath.localeCompare(right.toPath))
}

export function graphEdgesForFilter(edges: GraphEdge[], filter: RelationFilter): GraphEdge[] {
  return filter === 'ALL' ? edges : edges.filter(edge => edge.kind === filter
    || filter === 'DOCUMENT_REFERENCE' && edge.kind === 'REFERENCE_SOURCE_UNKNOWN')
}

export function selectGraphPath(paths: Set<string>, requested: string, current: string): string {
  return paths.has(requested) ? requested : current
}

export function centerGraphPoint(point: GraphPoint, width: number, height: number, scale: number): GraphPoint {
  return { x: width / 2 - point.x * scale, y: height / 2 - point.y * scale }
}

export function zoomGraphView(view: GraphView, width: number, height: number, scale: number): GraphView {
  const ratio = scale / view.scale
  return {
    scale,
    x: width / 2 - (width / 2 - view.x) * ratio,
    y: height / 2 - (height / 2 - view.y) * ratio,
  }
}

export function graphCoverageMessage(nodeCount: number, complete: boolean): string | null {
  if (!nodeCount) return complete
    ? 'В выбранном завершённом сборе нет файлов для графа.'
    : 'В сборе нет доступных файлов графа; сведения о связях неполные.'
  return complete ? null : 'Сведения о графе неполные. Показаны связи, доступные в сохранённых данных сбора.'
}

export function layoutGraph(nodes: GraphNodeInput[], sourceEdges: GraphEdgeInput[]): GraphLayout {
  if (!nodes.length) return { positions: new Map(), width: 0, height: 0 }
  const paths = [...new Set(nodes.map(node => node.path))].sort((left, right) => left.localeCompare(right))
  const known = new Set(paths)
  const edges = uniqueGraphEdges(sourceEdges, known)
  const adjacency = new Map(paths.map(path => [path, new Set<string>()]))
  for (const edge of edges) {
    adjacency.get(edge.fromPath)?.add(edge.toPath)
    adjacency.get(edge.toPath)?.add(edge.fromPath)
  }

  const visited = new Set<string>()
  const components: string[][] = []
  for (const path of paths) {
    if (visited.has(path)) continue
    const component: string[] = []
    const queue = [path]
    visited.add(path)
    while (queue.length) {
      const current = queue.shift()!
      component.push(current)
      for (const neighbor of adjacency.get(current) ?? []) {
        if (visited.has(neighbor)) continue
        visited.add(neighbor)
        queue.push(neighbor)
      }
    }
    components.push(component)
  }

  const linked = components.filter(component => component.length > 1).sort((left, right) => right.length - left.length
    || left[0].localeCompare(right[0]))
  const isolated = components.filter(component => component.length === 1).map(component => component[0])
  const positions = new Map<string, GraphPoint>()
  const padding = 56
  const componentGap = 116
  const layerGap = GRAPH_NODE_WIDTH + 112
  const rowGap = GRAPH_NODE_HEIGHT + 32
  const layerColumnWidth = GRAPH_NODE_WIDTH + 32
  const maxRowWidth = 4200
  let cursorX = padding
  let cursorY = padding
  let rowHeight = 0
  let connectedWidth = 0
  let connectedHeight = 0

  for (const component of linked) {
    const levels = new Map<string, number>()
    const queue = [component[0]]
    levels.set(component[0], 0)
    for (let index = 0; index < queue.length; index++) {
      const current = queue[index]
      for (const neighbor of adjacency.get(current) ?? []) {
        if (levels.has(neighbor)) continue
        levels.set(neighbor, levels.get(current)! + 1)
        queue.push(neighbor)
      }
    }
    const layers = new Map<number, string[]>()
    for (const path of component) {
      const level = levels.get(path) ?? 0
      layers.set(level, [...(layers.get(level) ?? []), path])
    }
    const orderedLayers = [...layers.entries()].sort(([left], [right]) => left - right)
    const metrics = orderedLayers.map(([level, pathsAtLevel]) => {
      const columns = Math.max(1, Math.ceil(Math.sqrt(pathsAtLevel.length * 1.5 * rowGap / layerColumnWidth)))
      const rows = Math.ceil(pathsAtLevel.length / columns)
      return { level, paths: pathsAtLevel, columns, width: columns * layerColumnWidth, height: rows * rowGap }
    })
    const layerHeight = Math.max(...metrics.map(layer => layer.height))
    const width = padding * 2 + metrics.reduce((sum, layer) => sum + layer.width, 0)
      + Math.max(0, metrics.length - 1) * layerGap
    const height = padding * 2 + layerHeight
    if (cursorX > padding && cursorX + width > maxRowWidth) {
      connectedWidth = Math.max(connectedWidth, cursorX - componentGap + padding)
      cursorX = padding
      cursorY += rowHeight + componentGap
      rowHeight = 0
    }
    let layerX = cursorX + padding
    for (const layer of metrics) {
      const blockHeight = layer.height
      layer.paths.forEach((path, index) => positions.set(path, {
        x: layerX + (index % layer.columns) * layerColumnWidth + GRAPH_NODE_WIDTH / 2,
        y: cursorY + padding + (layerHeight - blockHeight) / 2
          + Math.floor(index / layer.columns) * rowGap + GRAPH_NODE_HEIGHT / 2,
      }))
      layerX += layer.width + layerGap
    }
    cursorX += width + componentGap
    rowHeight = Math.max(rowHeight, height)
    connectedHeight = Math.max(connectedHeight, cursorY + height)
  }

  connectedWidth = Math.max(connectedWidth, cursorX > padding ? cursorX - componentGap + padding : 0)
  let width = Math.max(padding * 2, connectedWidth)
  let height = Math.max(padding * 2, connectedHeight + (isolated.length ? componentGap : 0))
  if (isolated.length) {
    const columns = Math.min(isolated.length, Math.ceil(Math.sqrt(isolated.length * 1.6 * rowGap / (GRAPH_NODE_WIDTH + 32))))
    const startY = connectedHeight ? connectedHeight + componentGap : padding
    isolated.forEach((path, index) => positions.set(path, {
      x: padding + (index % columns) * (GRAPH_NODE_WIDTH + 32) + GRAPH_NODE_WIDTH / 2,
      y: startY + Math.floor(index / columns) * rowGap + rowGap / 2,
    }))
    width = Math.max(width, padding * 2 + columns * (GRAPH_NODE_WIDTH + 32))
    height = Math.max(height, startY + Math.ceil(isolated.length / columns) * rowGap + padding)
  }
  return { positions, width, height }
}

export function noGraphResultMessage(mode: string) {
  return mode === 'linked'
    ? 'В выбранном завершённом сборе прямые ссылки на другие файлы не обнаружены. Это не означает, что файлы отсутствуют или не используются.'
    : 'В выбранном результате коллекции файлы не найдены.'
}

export function relationLabel(kind: RelationKind, sharedFragments: number) {
  if (kind === 'IDENTICAL_CONTENT') return 'Точный дубликат · одинаковый SHA‑256'
  if (kind === 'SHARED_IDENTIFIERS') return `Совпали отпечатки идентификаторов · ${sharedFragments}`
  return `Общие фрагменты текста · ${sharedFragments}`
}

export function referenceProofLabel(kind: string) {
  if (kind === 'DOCUMENT_LINK') return 'Явная ссылка из документа'
  if (kind === 'FILE_MENTION') return 'Упоминание имени файла (не подтверждает зависимость)'
  return 'Ссылка из старой записи без классификации'
}

export function runUnavailableMessage(status: number | undefined) {
  return status === 409
    ? 'Для этого подключения пока нет доступного завершённого сбора. Запустите сбор и выберите его после завершения.'
    : null
}
