import test from 'node:test'
import assert from 'node:assert/strict'
import {
  contentRelationsVisible,
  centerGraphPoint,
  graphCoverageMessage,
  graphEdgesForFilter,
  GRAPH_NODE_HEIGHT,
  GRAPH_NODE_WIDTH,
  layoutGraph,
  modeAfterRelationFilter,
  noGraphResultMessage,
  referenceProofLabel,
  referenceRelationsVisible,
  relationLabel,
  runUnavailableMessage,
  selectGraphPath,
  targetMissing,
  uniqueGraphEdges,
  zoomGraphView,
} from '../src/dependencyGraph.ts'

test('graph filters keep reference edges separate from content matches', () => {
  assert.equal(referenceRelationsVisible('ALL'), true)
  assert.equal(referenceRelationsVisible('DOCUMENT_REFERENCE'), true)
  assert.equal(referenceRelationsVisible('IDENTICAL_CONTENT'), false)
  assert.equal(contentRelationsVisible('DOCUMENT_REFERENCE'), false)
  assert.equal(contentRelationsVisible('SHARED_FRAGMENTS'), true)
  assert.equal(modeAfterRelationFilter('linked', 'SHARED_FRAGMENTS'), 'graph')
  assert.equal(modeAfterRelationFilter('linked', 'DOCUMENT_REFERENCE'), 'linked')
})

test('relationship labels never claim an uncalculated near-duplicate percentage', () => {
  assert.match(relationLabel('IDENTICAL_CONTENT', 0), /SHA/)
  assert.equal(relationLabel('SHARED_FRAGMENTS', 7), 'Общие фрагменты текста · 7')
  assert.equal(relationLabel('SHARED_IDENTIFIERS', 2), 'Совпали отпечатки идентификаторов · 2')
})

test('stale recommendation targets are reported only after a completed lookup', () => {
  const items = [{ path: 's3://docs/current.txt' }]
  assert.equal(targetMissing(items, 's3://docs/old.txt', 's3://docs/old.txt', false), true)
  assert.equal(targetMissing(undefined, 's3://docs/old.txt', 's3://docs/old.txt', false), false)
  assert.equal(targetMissing(items, 's3://docs/old.txt', 's3://docs/current.txt', false), false)
  assert.equal(targetMissing(items, 's3://docs/old.txt', 's3://docs/old.txt', true), false)
})

test('empty and failed collection states stay distinct from a successful empty graph', () => {
  assert.match(noGraphResultMessage('linked'), /не обнаружены/)
  assert.match(noGraphResultMessage('graph'), /файлы не найдены/)
  assert.match(runUnavailableMessage(409), /завершённого сбора/)
  assert.equal(runUnavailableMessage(500), null)
})

test('reference evidence labels distinguish links, file mentions, and legacy records', () => {
  assert.equal(referenceProofLabel('DOCUMENT_LINK'), 'Явная ссылка из документа')
  assert.equal(referenceProofLabel('FILE_MENTION'), 'Упоминание имени файла (не подтверждает зависимость)')
  assert.equal(referenceProofLabel('REFERENCE_SOURCE_UNKNOWN'), 'Ссылка из старой записи без классификации')
})

const edge = (fromPath, toPath, kind, directed = false) => ({
  fromPath, toPath, kind, directed, sharedFragments: 4, basis: 'test', algorithm: 'test-v1', evidence: [],
})

test('graph keeps directed links directed and deduplicates reciprocal undirected relationships', () => {
  const edges = uniqueGraphEdges([
    edge('a', 'b', 'DOCUMENT_REFERENCE', true),
    edge('a', 'b', 'DOCUMENT_REFERENCE', true),
    edge('a', 'b', 'IDENTICAL_CONTENT'),
    edge('b', 'a', 'IDENTICAL_CONTENT'),
    edge('b', 'a', 'SHARED_FRAGMENTS'),
    edge('a', 'b', 'SHARED_FRAGMENTS'),
    edge('a', 'a', 'SHARED_IDENTIFIERS'),
  ])
  assert.equal(edges.length, 3)
  assert.equal(edges.filter(item => item.kind === 'DOCUMENT_REFERENCE' && item.directed).length, 1)
  assert.equal(edges.filter(item => item.kind === 'IDENTICAL_CONTENT' && !item.directed).length, 1)
  assert.equal(edges.filter(item => item.kind === 'SHARED_FRAGMENTS' && !item.directed).length, 1)
  assert.equal(graphEdgesForFilter(edges, 'DOCUMENT_REFERENCE').length, 1)
  assert.equal(graphEdgesForFilter(edges, 'IDENTICAL_CONTENT').length, 1)
})

test('network layout positions all connected and isolated files without overlaps', () => {
  const nodes = ['a', 'b', 'c', ...Array.from({ length: 57 }, (_, index) => `isolated-${index}`)].map(path => ({ path }))
  const layout = layoutGraph(nodes, [edge('a', 'b', 'DOCUMENT_REFERENCE', true), edge('b', 'c', 'SHARED_FRAGMENTS')])
  assert.equal(layout.positions.size, nodes.length)
  assert.ok(layout.width > 0 && layout.height > 0)
  assert.equal(new Set([...layout.positions.values()].map(point => `${point.x},${point.y}`)).size, nodes.length)
  const points = [...layout.positions.values()]
  for (let left = 0; left < points.length; left++) for (let right = left + 1; right < points.length; right++) {
    const dx = Math.abs(points[left].x - points[right].x)
    const dy = Math.abs(points[left].y - points[right].y)
    assert.ok(dx >= GRAPH_NODE_WIDTH || dy >= GRAPH_NODE_HEIGHT, `node bounds overlap at ${left} and ${right}`)
  }
  assert.deepEqual(centerGraphPoint({ x: 100, y: 80 }, 500, 300, 2), { x: 50, y: -10 })
})

test('wide graph layers use compact grids instead of one tall column', () => {
  const nodes = Array.from({ length: 41 }, (_, index) => ({ path: `node-${index}` }))
  const edges = nodes.slice(1).map(node => edge('node-0', node.path, 'SHARED_FRAGMENTS'))
  const layout = layoutGraph(nodes, edges)

  assert.equal(layout.positions.size, nodes.length)
  assert.ok(layout.width < 2200)
  assert.ok(layout.height < 1000)
  const points = [...layout.positions.values()]
  for (let left = 0; left < points.length; left++) for (let right = left + 1; right < points.length; right++) {
    const dx = Math.abs(points[left].x - points[right].x)
    const dy = Math.abs(points[left].y - points[right].y)
    assert.ok(dx >= GRAPH_NODE_WIDTH || dy >= GRAPH_NODE_HEIGHT, `node bounds overlap at ${left} and ${right}`)
  }
})

test('layout bounds include components placed on earlier wrapped rows', () => {
  const nodes = Array.from({ length: 123 }, (_, index) => ({ path: `group-${Math.floor(index / 41)}-node-${index % 41}` }))
  const edges = []
  for (let group = 0; group < 3; group++) {
    const hub = `group-${group}-node-0`
    for (let index = 1; index < 41; index++) edges.push(edge(hub, `group-${group}-node-${index}`, 'SHARED_FRAGMENTS'))
  }
  const layout = layoutGraph(nodes, edges)

  assert.equal(layout.positions.size, nodes.length)
  for (const point of layout.positions.values()) {
    assert.ok(point.x + GRAPH_NODE_WIDTH / 2 <= layout.width)
    assert.ok(point.y + GRAPH_NODE_HEIGHT / 2 <= layout.height)
  }
})

test('opening a related node can be repeated and ignores paths outside this completed run', () => {
  const paths = new Set(['one', 'two', 'three'])
  let selected = 'one'
  selected = selectGraphPath(paths, 'two', selected)
  selected = selectGraphPath(paths, 'three', selected)
  selected = selectGraphPath(paths, 'missing', selected)
  assert.equal(selected, 'three')
})

test('zoom buttons keep the viewport center anchored while scaling', () => {
  assert.deepEqual(zoomGraphView({ scale: 0.5, x: 10, y: 20 }, 1000, 800, 1), {
    scale: 1, x: -480, y: -360,
  })
})

test('empty and incomplete graph states are explained explicitly', () => {
  assert.match(graphCoverageMessage(0, true), /нет файлов/)
  assert.match(graphCoverageMessage(0, false), /неполные/)
  assert.match(graphCoverageMessage(4, false), /неполные/)
  assert.equal(graphCoverageMessage(4, true), null)
})
