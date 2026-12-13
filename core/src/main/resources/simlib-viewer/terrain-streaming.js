(function () {
  'use strict';

  // Terrain is intentionally kept out of the legacy monolithic vertex buffer.
  // Every entry below owns an independent VBO/IBO and can change LOD without
  // stalling or reallocating the rest of the world.
  let COARSEST_LOD = 4;
  const FETCH_CONCURRENCY = 12;
  const MAX_PENDING_UPLOADS = 24;
  const UPLOADS_PER_TICK = 12;
  // Time-boxed upload budget per frame: 12 bufferData calls can stall the pipeline and
  // was a big part of the fast-fly mouse damping. Spend at most this long uploading.
  const UPLOAD_BUDGET_MS = 3.0;
  const STREAM_TICK_MS = 160;
  // Coarsest-LOD tiles are merged into 4x4-tile mega buckets so the far layer costs
  // ~256 draw calls instead of one per tile (thousands at altitude).
  const FAR_BUCKET_SHIFT = 2;
  const GPU_BUDGET_BYTES = 384 * 1024 * 1024;
  let LOD_DISTANCES = [192, 512, 1280, 3072];
  const LOD_HYSTERESIS = 1.16;

  const stream = {
    worldId: '',
    manifest: null,
    descriptors: new Map(),
    resident: new Map(),
    inFlight: new Map(),
    pendingUploads: [],
    pendingKeys: new Set(),
    manifestRequest: null,
    queue: [],
    queueDirty: false,
    activeFetches: 0,
    lastTick: 0,
    lastRebuild: 0,
    gpuBytes: 0,
    loadedCoarse: 0,
    visibleTiles: 0,
    drawnTriangles: 0,
    tileProgram: null,
    uintIndices: false,
    generation: 1,
    firstDraw: null,
    startedAt: null,
    farBuckets: new Map(),
    farBucketDirty: new Set(),
    // Tiles whose mesh must be refetched because a chunk inside them (or in their
    // boundary halo) changed. The old geometry keeps rendering until the replacement
    // upload lands — destroying it eagerly used to punch visible holes around every
    // terrain update (3x3 tiles per changed chunk).
    staleKeys: new Set(),
    // Terrain diagnostics: the status line reports where the stream stands so
    // "terrain won't load" reports become self-identifying (manifest error vs empty manifest
    // vs fetch failures vs everything-loaded-but-not-drawn).
    manifestError: '',
    tileFailures: 0,
    lastTileError: ''
  };

  function tileKey(x, z) {
    return x + ',' + z;
  }

  function destroyResident(resident) {
    if (!resident || !glRenderer) return;
    const glContext = glRenderer.gl;
    if (resident.vertexBuffer) glContext.deleteBuffer(resident.vertexBuffer);
    if (resident.indexBuffer) glContext.deleteBuffer(resident.indexBuffer);
    stream.gpuBytes = Math.max(0, stream.gpuBytes - (resident.gpuBytes || 0));
    if (resident.lod === COARSEST_LOD) markFarBucketDirty(resident.tileX, resident.tileZ);
  }

  function resetStream() {
    stream.generation++;
    stream.manifestRequest = null;
    stream.firstDraw = null;
    stream.startedAt = stream.startedAt === null ? 0 : performance.now();
    for (const request of stream.inFlight.values()) {
      request.controller.abort();
    }
    stream.inFlight.clear();
    stream.activeFetches = 0;
    stream.pendingUploads.length = 0;
    stream.pendingKeys.clear();
    stream.queueDirty = false;
    for (const resident of stream.resident.values()) {
      destroyResident(resident);
    }
    stream.resident.clear();
    stream.descriptors.clear();
    stream.manifest = null;
    stream.worldId = '';
    stream.queue.length = 0;
    stream.gpuBytes = 0;
    stream.loadedCoarse = 0;
    stream.visibleTiles = 0;
    stream.drawnTriangles = 0;
    stream.manifestError = '';
    stream.tileFailures = 0;
    stream.lastTileError = '';
    for (const bucket of stream.farBuckets.values()) destroyFarBucket(bucket);
    stream.farBuckets.clear();
    stream.farBucketDirty.clear();
    stream.staleKeys.clear();
    lastTerrainVersion = -1;
  }

  function farBucketKey(tileX, tileZ) {
    return (tileX >> FAR_BUCKET_SHIFT) + ',' + (tileZ >> FAR_BUCKET_SHIFT);
  }

  function destroyFarBucket(bucket) {
    if (!bucket || !glRenderer) return;
    const glContext = glRenderer.gl;
    if (bucket.vertexBuffer) glContext.deleteBuffer(bucket.vertexBuffer);
    if (bucket.colorBuffer) glContext.deleteBuffer(bucket.colorBuffer);
    if (bucket.indexBuffer) glContext.deleteBuffer(bucket.indexBuffer);
    stream.gpuBytes = Math.max(0, stream.gpuBytes - (bucket.gpuBytes || 0));
  }

  /** Marks the mega bucket holding one coarse tile dirty so it rebuilds next frame. */
  function markFarBucketDirty(tileX, tileZ) {
    stream.farBucketDirty.add(farBucketKey(tileX, tileZ));
  }

  const legacyResetTerrainCache = resetTerrainCache;
  resetTerrainCache = function () {
    legacyResetTerrainCache();
    resetStream();
  };

  function invalidateDescriptorAndNeighbors(x, z) {
    // Mark dirty instead of destroying: rebuildQueue refetches each stale tile at its
    // current desired LOD and the upload replaces the old copy in place (resident swap
    // or bucket re-append). A changed tile is also caught by the tileVersion mismatch;
    // the stale flag additionally forces the 8 halo neighbours (whose descriptor version
    // does NOT change although their boundary faces depend on the changed chunk).
    for (let dz = -1; dz <= 1; dz++) {
      for (let dx = -1; dx <= 1; dx++) {
        stream.staleKeys.add(tileKey(x + dx, z + dz));
      }
    }
    stream.queueDirty = true;
  }

  async function ensureManifest(force) {
    const worldId = worldEl.value || 'main';
    // Let the first snapshot set the player camera before choosing the startup tiles.
    if (!lastSnapshot || lastWorldId !== worldId) return null;
    if (!force && stream.manifest && stream.worldId === worldId
        && (!stream.manifest.partial || performance.now() < stream.expandAfter)) {
      return stream.manifest;
    }
    if (stream.manifestRequest) return stream.manifestRequest;
    const generation = stream.generation;
    if (!stream.manifest) {
      stream.nearX = Math.floor(camera.x / 128);
      stream.nearZ = Math.floor(camera.z / 128);
    }
    const near = stream.manifest ? '' : '&nearX=' + stream.nearX + '&nearZ=' + stream.nearZ;
    stream.manifestRequest = fetch('/api/terrain/manifest?world=' + encodeURIComponent(worldId) + near, {
      cache: 'no-store'
    }).then(function (response) {
      if (!response.ok) throw new Error('terrain manifest HTTP ' + response.status);
      return response.json();
    }).then(function (manifest) {
      if (generation !== stream.generation || worldId !== (worldEl.value || 'main')) return null;
      if (!manifest || manifest.formatVersion !== 1 || !Array.isArray(manifest.tiles)) {
        throw new Error('unsupported terrain manifest');
      }

      stream.manifestError = '';
      const oldDescriptors = stream.descriptors;
      const expanding = stream.manifest && stream.manifest.partial;
      const nextDescriptors = new Map();
      for (const tile of manifest.tiles) {
        const key = tileKey(tile.x, tile.z);
        nextDescriptors.set(key, tile);
        const old = oldDescriptors.get(key);
        // Most new keys on expansion simply lie outside the initial window.
        const added = !old && oldDescriptors.size && (!expanding ||
          (stream.manifest.terrainVersion !== manifest.terrainVersion
            && Math.abs(tile.x - stream.nearX) <= 2 && Math.abs(tile.z - stream.nearZ) <= 2));
        if ((old && String(old.version) !== String(tile.version)) || added) {
          invalidateDescriptorAndNeighbors(tile.x, tile.z);
        }
      }
      for (const [key] of oldDescriptors) {
        if (!nextDescriptors.has(key)) {
          const previous = oldDescriptors.get(key);
          invalidateDescriptorAndNeighbors(previous.x, previous.z);
          stream.staleKeys.delete(key);
          const resident = stream.resident.get(key);
          if (resident) destroyResident(resident);
          stream.resident.delete(key);
          // Drop the coarse copy too, otherwise the vanished tile keeps rendering
          // forever from its mega bucket (no new version will ever replace it).
          const parts = key.split(',');
          const bucket = stream.farBuckets.get(farBucketKey(Number(parts[0]), Number(parts[1])));
          if (bucket && bucket.tiles.delete(key)) {
            bucket.dirty = true;
          }
        }
      }

      stream.worldId = worldId;
      COARSEST_LOD = manifest.lods && manifest.lods.length === 6 ? 5 : 4;
      LOD_DISTANCES = COARSEST_LOD === 5 ? [192, 512, 1280, 3072, 6144] : [192, 512, 1280, 3072];
      stream.manifest = manifest;
      // A full legacy scan can occupy an HTTP worker for seconds. Start it after
      // the first draw, with a timeout for invisible or empty startup tiles.
      if (manifest.partial) stream.expandAfter = performance.now() + 1000;
      stream.descriptors = nextDescriptors;
      lastTerrainVersion = Number(manifest.terrainVersion) || 0;
      rebuildQueue();
      pumpRequests();
      updateSceneStatus(' streaming');
      // If the camera is outside known coverage, fall through immediately.
      if (manifest.partial && !manifest.tiles.length) {
        setTimeout(() => { if (generation === stream.generation) scheduleTerrainSync(true); }, 0);
      }
      return manifest;
    }).catch(function (error) {
      // Recorded for the status diagnostics; the caller decides the user-facing status.
      if (generation !== stream.generation) return null;
      stream.manifestError = (error && error.message) || String(error);
      throw error;
    }).finally(function () {
      if (generation === stream.generation) stream.manifestRequest = null;
    });
    return stream.manifestRequest;
  }

  function tileDistance(tile) {
    const tileSize = (stream.manifest ? stream.manifest.tileChunks : 8) * 16;
    const cx = (tile.x + 0.5) * tileSize;
    const cz = (tile.z + 0.5) * tileSize;
    return Math.hypot(cx - camera.x, cz - camera.z);
  }

  function desiredLod(distance, resident) {
    let level = COARSEST_LOD;
    for (let i = 0; i < LOD_DISTANCES.length; i++) {
      if (distance < LOD_DISTANCES[i]) {
        level = i;
        break;
      }
    }
    if (resident && level > resident.lod && distance < LOD_DISTANCES[Math.min(level, LOD_DISTANCES.length - 1)] * LOD_HYSTERESIS) {
      return resident.lod;
    }
    return level;
  }

  function forwardPriority(tile) {
    const tileSize = (stream.manifest ? stream.manifest.tileChunks : 8) * 16;
    const dx = (tile.x + 0.5) * tileSize - camera.x;
    const dz = (tile.z + 0.5) * tileSize - camera.z;
    const length = Math.hypot(dx, dz) || 1;
    const dot = (dx * Math.sin(camera.yaw) + dz * Math.cos(camera.yaw)) / length;
    return -dot * 96;
  }

  const queueRebuildPose = { x: 0, z: 0, yaw: 0, valid: false };

  /** True when the camera moved/turned enough that queue priorities meaningfully changed. */
  function queuePrioritiesStale() {
    if (!queueRebuildPose.valid) return true;
    const dx = camera.x - queueRebuildPose.x;
    const dz = camera.z - queueRebuildPose.z;
    if (dx * dx + dz * dz > 64) return true;
    let dyaw = Math.abs(camera.yaw - queueRebuildPose.yaw) % (Math.PI * 2);
    if (dyaw > Math.PI) dyaw = Math.PI * 2 - dyaw;
    return dyaw > 0.5;
  }

  function rebuildQueue() {
    stream.queueDirty = false;
    stream.lastRebuild = performance.now();
    queueRebuildPose.x = camera.x;
    queueRebuildPose.z = camera.z;
    queueRebuildPose.yaw = camera.yaw;
    queueRebuildPose.valid = true;
    if (!stream.manifest) return;
    const tasks = [];
    for (const [key, tile] of stream.descriptors) {
      if (stream.inFlight.has(key) || stream.pendingKeys.has(key)) {
        continue;
      }
      const loaded = tileLoadedState(key, tile);
      const distance = tileDistance(tile);
      const targetLod = loaded ? desiredLod(distance, { lod: loaded.lod }) : COARSEST_LOD;
      // Stale (chunk changed under it) or version-mismatched tiles refetch at their
      // current target LOD; the old copy keeps drawing until the upload replaces it.
      // The stale flag is consumed only when the tile is actually queued — if it is
      // skipped due to an in-flight/pending fetch (started before the invalidation),
      // the flag survives so the NEXT rebuild requeues it after that stale upload lands.
      const stale = stream.staleKeys.delete(key);
      if (!stale && loaded && loaded.lod === targetLod && String(loaded.tileVersion) === String(tile.version)) {
        continue;
      }
      // Give the camera a coarse footprint first, then refine the foreground
      // before streaming distant tiles. Keep a coarse copy until its replacement arrives.
      const priority = distance + forwardPriority(tile)
        + (!loaded ? 0 : targetLod === 0 ? 192 : targetLod === 1 ? 768 : 1_000_000);
      tasks.push({ key: key, tile: tile, lod: targetLod, priority: priority });
    }
    tasks.sort(function (a, b) { return a.priority - b.priority; });
    stream.queue = tasks;
  }

  function pumpRequests() {
    if (!stream.manifest || stream.pendingUploads.length >= MAX_PENDING_UPLOADS) return;
    const limit = stream.firstDraw === null && stream.manifest.partial ? 2 : FETCH_CONCURRENCY;
    while (stream.activeFetches < limit && stream.queue.length > 0
        && stream.pendingUploads.length < MAX_PENDING_UPLOADS) {
      const task = stream.queue.shift();
      if (stream.inFlight.has(task.key)) continue;
      fetchTile(task);
    }
  }

  function fetchTile(task) {
    const controller = new AbortController();
    const generation = stream.generation;
    stream.activeFetches++;
    stream.inFlight.set(task.key, { controller: controller, lod: task.lod });
    const url = '/api/terrain/tile?world=' + encodeURIComponent(stream.worldId)
      + '&x=' + encodeURIComponent(task.tile.x)
      + '&z=' + encodeURIComponent(task.tile.z)
      + '&lod=' + encodeURIComponent(task.lod);
    fetch(url, { cache: 'no-store', signal: controller.signal })
      .then(function (response) {
        if (!response.ok) throw new Error('terrain tile HTTP ' + response.status);
        return response.arrayBuffer();
      })
      .then(function (buffer) {
        if (generation !== stream.generation || !stream.descriptors.has(task.key)) return;
        const parsed = parseTile(buffer);
        stream.pendingUploads.push({
          key: task.key,
          tile: task.tile,
          lod: task.lod,
          parsed: parsed
        });
        stream.pendingKeys.add(task.key);
      })
      .catch(function (error) {
        if (error.name !== 'AbortError') {
          console.error('terrain tile failed:', error);
          stream.tileFailures++;
          stream.lastTileError = (error && error.message) || String(error);
        }
      })
      .finally(function () {
        if (generation !== stream.generation) return;
        stream.inFlight.delete(task.key);
        stream.activeFetches = Math.max(0, stream.activeFetches - 1);
        pumpRequests();
      });
  }

  function parseTile(buffer) {
    if (!buffer || buffer.byteLength < 64) throw new Error('short SLMT tile');
    const view = new DataView(buffer);
    const magic = String.fromCharCode(view.getUint8(0), view.getUint8(1), view.getUint8(2), view.getUint8(3));
    const version = view.getUint16(4, false);
    const headerBytes = view.getUint16(6, false);
    if (magic !== 'SLMT' || version !== 1 || headerBytes < 64) {
      throw new Error('unsupported terrain tile ' + magic + ' v' + version);
    }
    const vertexCount = view.getUint32(52, false);
    const indexCount = view.getUint32(56, false);
    const vertexBytes = vertexCount * 12;
    const indexOffset = headerBytes + vertexBytes;
    if (indexOffset + indexCount * 4 !== buffer.byteLength) {
      throw new Error('invalid SLMT tile length');
    }
    return {
      buffer: buffer,
      headerBytes: headerBytes,
      vertexCount: vertexCount,
      indexCount: indexCount,
      indexOffset: indexOffset,
      terrainVersion: readInt64Number(view, 8),
      contentVersion: readInt64Number(view, 16),
      tileX: view.getInt32(24, false),
      tileZ: view.getInt32(28, false),
      originX: view.getFloat32(32, false),
      originZ: view.getFloat32(36, false),
      scale: view.getFloat32(40, false),
      minY: view.getFloat32(44, false),
      maxY: view.getFloat32(48, false),
      tileChunks: view.getUint16(60, false),
      lodStep: view.getUint16(62, false)
    };
  }

  /** Appends a coarse tile's geometry (converted to world float32) into its mega bucket. */
  function appendFarTileGeometry(bucket, item, parsed) {
    const view = new DataView(parsed.buffer);
    const vCount = parsed.vertexCount;
    const iCount = parsed.indexCount;
    const stride = 12;
    const vOff = parsed.headerBytes;
    const iOff = parsed.indexOffset;
    const scale = parsed.scale;
    const ox = parsed.originX;
    const oz = parsed.originZ;
    const verts = new Float32Array(vCount * 3);
    const colors = new Uint8Array(vCount * 4);
    for (let v = 0; v < vCount; v++) {
      const base = vOff + v * stride;
      verts[v * 3] = ox + view.getInt16(base, true) * scale;
      verts[v * 3 + 1] = view.getInt16(base + 2, true) * scale;
      verts[v * 3 + 2] = oz + view.getInt16(base + 4, true) * scale;
      colors[v * 4] = view.getUint8(base + 6);
      colors[v * 4 + 1] = view.getUint8(base + 7);
      colors[v * 4 + 2] = view.getUint8(base + 8);
      colors[v * 4 + 3] = view.getUint8(base + 9);
    }
    const indices = new Uint32Array(iCount);
    for (let i = 0; i < iCount; i++) {
      indices[i] = view.getUint32(iOff + i * 4, true);
    }
    bucket.tiles.set(item.key, {
      verts: verts, colors: colors, indices: indices,
      tileX: parsed.tileX, tileZ: parsed.tileZ, tileVersion: item.tile.version
    });
  }

  /** Loaded-check across fine residents and coarse mega-bucket tiles. */
  function tileLoadedState(key, tile) {
    const resident = stream.resident.get(key);
    if (resident) {
      return { lod: resident.lod, tileVersion: resident.tileVersion };
    }
    const bucket = stream.farBuckets.get(farBucketKey(tile.x, tile.z));
    if (bucket) {
      const geom = bucket.tiles.get(key);
      if (geom) {
        return { lod: COARSEST_LOD, tileVersion: geom.tileVersion };
      }
    }
    return null;
  }

  function processOneUpload() {
    if (!glRenderer || stream.pendingUploads.length === 0) return;
    const item = stream.pendingUploads.shift();
    stream.pendingKeys.delete(item.key);
    if (!stream.descriptors.has(item.key)) return;
    const parsed = item.parsed;
    const glContext = glRenderer.gl;

    // Coarsest-LOD tiles go into 4x4-tile mega buckets instead of personal VBOs.
    if (item.lod === COARSEST_LOD) {
      const oldCoarse = stream.resident.get(item.key);
      if (oldCoarse) {
        // A fine resident already covers this tile. A late/stale coarse upload must
        // not evict it unless coarse is genuinely the desired LOD right now (camera
        // far). Otherwise the coarse copy would take over the surface AND — because
        // destroying a resident without deleting its map entry used to make the tile
        // read as "fine already loaded" — permanently block any re-refinement, which
        // is exactly the "fine loaded but coarse still covers it" failure.
        const distance = tileDistance({ x: parsed.tileX, z: parsed.tileZ });
        if (desiredLod(distance, oldCoarse) !== COARSEST_LOD) {
          stream.queueDirty = true;
          pumpRequests();
          return;
        }
        destroyResident(oldCoarse);
        stream.resident.delete(item.key);
      }
      const bkey = farBucketKey(parsed.tileX, parsed.tileZ);
      let bucket = stream.farBuckets.get(bkey);
      if (!bucket) {
        bucket = {
          key: bkey,
          tiles: new Map(),
          vertexBuffer: null,
          colorBuffer: null,
          indexBuffer: null,
          gpuBytes: 0,
          dirty: true,
          centerX: 0,
          centerY: 0,
          centerZ: 0,
          radius: 0
        };
        stream.farBuckets.set(bkey, bucket);
      }
      appendFarTileGeometry(bucket, item, parsed);
      bucket.dirty = true;
      stream.queueDirty = true;
      pumpRequests();
      return;
    }

    // Going fine: drop the stale coarse copy so the tile is never drawn twice, and
    // rebuild that bucket immediately — deferring it left the coarse copy on the GPU
    // for several frames, drawing both LODs on the same surface (z-fight flicker).
    // The rebuild must be forced with dirty=true: rebuildFarBucket early-returns on a
    // clean bucket, and without the flag the merged coarse geometry stayed on the GPU
    // indefinitely — a full stale coarse world kept rendering on top of the fine tiles
    // (floating 32m-snapped copies over structures, and the coarse boundary ring).
    const old = stream.resident.get(item.key);
    if (old) {
      destroyResident(old);
      stream.resident.delete(item.key);
    }
    const fb = stream.farBuckets.get(farBucketKey(parsed.tileX, parsed.tileZ));
    if (fb && fb.tiles.delete(item.key)) {
      fb.dirty = true;
      rebuildFarBucket(fb);
    }
    const vertexBuffer = glContext.createBuffer();
    const indexBuffer = glContext.createBuffer();
    glContext.bindBuffer(glContext.ARRAY_BUFFER, vertexBuffer);
    glContext.bufferData(
      glContext.ARRAY_BUFFER,
      new Uint8Array(parsed.buffer, parsed.headerBytes, parsed.vertexCount * 12),
      glContext.STATIC_DRAW
    );
    glContext.bindBuffer(glContext.ELEMENT_ARRAY_BUFFER, indexBuffer);
    glContext.bufferData(
      glContext.ELEMENT_ARRAY_BUFFER,
      new Uint32Array(parsed.buffer, parsed.indexOffset, parsed.indexCount),
      glContext.STATIC_DRAW
    );
    const gpuBytes = parsed.vertexCount * 12 + parsed.indexCount * 4;
    stream.gpuBytes += gpuBytes;
    stream.resident.set(item.key, {
      key: item.key,
      tileX: parsed.tileX,
      tileZ: parsed.tileZ,
      tileChunks: parsed.tileChunks,
      tileVersion: item.tile.version,
      lod: item.lod,
      lodStep: parsed.lodStep,
      originX: parsed.originX,
      originZ: parsed.originZ,
      scale: parsed.scale,
      minY: parsed.minY,
      maxY: parsed.maxY,
      indexCount: parsed.indexCount,
      vertexBuffer: vertexBuffer,
      indexBuffer: indexBuffer,
      gpuBytes: gpuBytes,
      lastVisible: performance.now()
    });
    enforceGpuBudget();
    // Queue rebuilds iterate and sort every descriptor (thousands of tiles). Doing that
    // per uploaded tile stalled the main thread for tens of milliseconds per frame while
    // streaming, which is exactly when fast camera moves felt like heavy damping. Mark
    // the queue dirty instead; the render pass rebuilds it at most once per frame.
    stream.queueDirty = true;
    pumpRequests();
  }

  function enforceGpuBudget() {
    if (stream.gpuBytes <= GPU_BUDGET_BYTES) return;
    const candidates = Array.from(stream.resident.values())
      .filter(function (resident) { return resident.lod < COARSEST_LOD; })
      .sort(function (a, b) {
        const ad = tileDistance({ x: a.tileX, z: a.tileZ });
        const bd = tileDistance({ x: b.tileX, z: b.tileZ });
        return bd - ad;
      });
    for (const resident of candidates) {
      if (stream.gpuBytes <= GPU_BUDGET_BYTES) break;
      destroyResident(resident);
      stream.resident.delete(resident.key);
    }
    if (stream.gpuBytes <= GPU_BUDGET_BYTES) return;
    // Still over budget: drop the farthest mega buckets last (they rebuild on demand).
    const farCandidates = Array.from(stream.farBuckets.values())
      .sort(function (a, b) {
        const ad = Math.hypot(a.centerX - camera.x, a.centerZ - camera.z);
        const bd = Math.hypot(b.centerX - camera.x, b.centerZ - camera.z);
        return bd - ad;
      });
    for (const bucket of farCandidates) {
      if (stream.gpuBytes <= GPU_BUDGET_BYTES) break;
      destroyFarBucket(bucket);
      bucket.tiles.clear();
      stream.farBuckets.delete(bucket.key);
    }
  }

  function countCoarseCoverage() {
    let count = 0;
    for (const key of stream.descriptors.keys()) {
      if (stream.resident.has(key)) count++;
    }
    for (const bucket of stream.farBuckets.values()) {
      for (const key of bucket.tiles.keys()) {
        if (stream.descriptors.has(key)) count++;
      }
    }
    stream.loadedCoarse = count;
  }

  function initTileProgram() {
    if (stream.tileProgram || !glRenderer) return stream.tileProgram;
    const glContext = glRenderer.gl;
    stream.uintIndices = typeof WebGL2RenderingContext !== 'undefined' && glContext instanceof WebGL2RenderingContext;
    if (!stream.uintIndices) {
      stream.uintIndices = !!glContext.getExtension('OES_element_index_uint');
    }
    if (!stream.uintIndices) throw new Error('32-bit terrain indices are not supported');
    const vertexShader = compileShader(glContext, glContext.VERTEX_SHADER, `
      attribute vec3 aTilePosition;
      attribute vec4 aTileColor;
      uniform vec2 uTileOrigin;
      uniform float uPositionScale;
      uniform vec3 uCamera;
      uniform vec2 uYaw;
      uniform vec2 uPitch;
      uniform vec2 uScale;
      uniform float uYOffset;
      uniform float uNear;
      uniform float uFar;
      varying vec3 vColor;
      varying float vRange;
      varying float vViewZ;
      void main() {
        vec3 world = vec3(
          uTileOrigin.x + aTilePosition.x * uPositionScale,
          aTilePosition.y * uPositionScale,
          uTileOrigin.y + aTilePosition.z * uPositionScale
        );
        vec3 d = world - uCamera;
        float x1 = d.x * uYaw.x - d.z * uYaw.y;
        float z1 = d.x * uYaw.y + d.z * uYaw.x;
        float y2 = d.y * uPitch.x - z1 * uPitch.y;
        float z2 = d.y * uPitch.y + z1 * uPitch.x;
        // Near-plane guard: clamp w so triangles crossing the camera plane stay bounded
        // instead of smearing giant flickering quads across the sky; vViewZ discards the
        // part that actually lies behind the near plane.
        float zc = max(z2, 0.05);
        // Standard perspective (1/z) depth: ndc z interpolates linearly in screen space,
        // matching the true hyperbolic view-z interpolation. The previous linear-z
        // mapping was exact only at vertices, so oblique quads depth-tested wrongly
        // against neighbours (far-field z-fighting between tiles).
        float ndcZ = (uFar + uNear) / (uFar - uNear)
          - (2.0 * uFar * uNear) / ((uFar - uNear) * zc);
        gl_Position = vec4(uScale.x * x1, uScale.y * y2 - uYOffset * zc, ndcZ * zc, zc);
        vColor = aTileColor.rgb;
        vRange = max(0.0, z2);
        vViewZ = z2;
      }
    `);
    const fragmentShader = compileShader(glContext, glContext.FRAGMENT_SHADER, `
      precision mediump float;
      varying vec3 vColor;
      varying float vRange;
      varying float vViewZ;
      void main() {
        if (vViewZ < 0.05) discard;
        gl_FragColor = vec4(vColor, 1.0);
      }
    `);
    const program = glContext.createProgram();
    glContext.attachShader(program, vertexShader);
    glContext.attachShader(program, fragmentShader);
    glContext.linkProgram(program);
    if (!glContext.getProgramParameter(program, glContext.LINK_STATUS)) {
      throw new Error(glContext.getProgramInfoLog(program) || 'terrain program link failed');
    }
    stream.tileProgram = {
      program: program,
      positionLoc: glContext.getAttribLocation(program, 'aTilePosition'),
      colorLoc: glContext.getAttribLocation(program, 'aTileColor'),
      originLoc: glContext.getUniformLocation(program, 'uTileOrigin'),
      positionScaleLoc: glContext.getUniformLocation(program, 'uPositionScale'),
      cameraLoc: glContext.getUniformLocation(program, 'uCamera'),
      yawLoc: glContext.getUniformLocation(program, 'uYaw'),
      pitchLoc: glContext.getUniformLocation(program, 'uPitch'),
      scaleLoc: glContext.getUniformLocation(program, 'uScale'),
      yOffsetLoc: glContext.getUniformLocation(program, 'uYOffset'),
      nearLoc: glContext.getUniformLocation(program, 'uNear'),
      farLoc: glContext.getUniformLocation(program, 'uFar')
    };
    return stream.tileProgram;
  }

  /** Rebuilds one dirty mega bucket's merged buffers from its tiles (world float32). */
  function rebuildFarBucket(bucket) {
    if (!glRenderer || !bucket || !bucket.dirty) return;
    // Defence in depth: a tile owned by a fine resident must never keep a coarse copy
    // in the merged buffer (the coarse upload path already refuses to add one).
    for (const key of bucket.tiles.keys()) {
      if (stream.resident.has(key)) bucket.tiles.delete(key);
    }
    let vTotal = 0;
    let iTotal = 0;
    for (const geom of bucket.tiles.values()) {
      vTotal += geom.verts.length / 3;
      iTotal += geom.indices.length;
    }
    const glContext = glRenderer.gl;
    const oldVertexBuffer = bucket.vertexBuffer;
    const oldColorBuffer = bucket.colorBuffer;
    const oldIndexBuffer = bucket.indexBuffer;
    const oldGpuBytes = bucket.gpuBytes;

    if (vTotal === 0 || iTotal === 0) {
      bucket.vertexBuffer = null;
      bucket.colorBuffer = null;
      bucket.indexBuffer = null;
      bucket.gpuBytes = 0;
      bucket.dirty = false;
      if (oldVertexBuffer) glContext.deleteBuffer(oldVertexBuffer);
      if (oldColorBuffer) glContext.deleteBuffer(oldColorBuffer);
      if (oldIndexBuffer) glContext.deleteBuffer(oldIndexBuffer);
      stream.gpuBytes = Math.max(0, stream.gpuBytes - oldGpuBytes);
      return;
    }

    const posData = new Float32Array(vTotal * 3);
    const colorData = new Uint8Array(vTotal * 4);
    const indexData = new Uint32Array(iTotal);
    let vBase = 0;
    let iBase = 0;
    let minX = Infinity, minY = Infinity, minZ = Infinity;
    let maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
    for (const geom of bucket.tiles.values()) {
      const vCount = geom.verts.length / 3;
      posData.set(geom.verts, vBase * 3);
      colorData.set(geom.colors, vBase * 4);
      for (let i = 0; i < geom.indices.length; i++) {
        indexData[iBase + i] = vBase + geom.indices[i];
      }
      for (let v = 0; v < vCount; v++) {
        const x = geom.verts[v * 3];
        const y = geom.verts[v * 3 + 1];
        const z = geom.verts[v * 3 + 2];
        if (x < minX) minX = x; if (x > maxX) maxX = x;
        if (y < minY) minY = y; if (y > maxY) maxY = y;
        if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
      }
      vBase += vCount;
      iBase += geom.indices.length;
    }

    const vertexBuffer = glContext.createBuffer();
    glContext.bindBuffer(glContext.ARRAY_BUFFER, vertexBuffer);
    glContext.bufferData(glContext.ARRAY_BUFFER, posData, glContext.STATIC_DRAW);
    const colorBuffer = glContext.createBuffer();
    glContext.bindBuffer(glContext.ARRAY_BUFFER, colorBuffer);
    glContext.bufferData(glContext.ARRAY_BUFFER, colorData, glContext.STATIC_DRAW);
    const indexBuffer = glContext.createBuffer();
    glContext.bindBuffer(glContext.ELEMENT_ARRAY_BUFFER, indexBuffer);
    glContext.bufferData(glContext.ELEMENT_ARRAY_BUFFER, indexData, glContext.STATIC_DRAW);
    const gpuBytes = posData.byteLength + colorData.byteLength + indexData.byteLength;
    bucket.vertexBuffer = vertexBuffer;
    bucket.colorBuffer = colorBuffer;
    bucket.indexBuffer = indexBuffer;
    bucket.gpuBytes = gpuBytes;
    bucket.dirty = false;
    bucket.centerX = (minX + maxX) * 0.5;
    bucket.centerY = (minY + maxY) * 0.5;
    bucket.centerZ = (minZ + maxZ) * 0.5;
    bucket.radius = Math.hypot(maxX - minX, maxY - minY, maxZ - minZ) * 0.5;
    bucket.indexCountTotal = iTotal;
    stream.gpuBytes += gpuBytes - oldGpuBytes;
    if (oldVertexBuffer) glContext.deleteBuffer(oldVertexBuffer);
    if (oldColorBuffer) glContext.deleteBuffer(oldColorBuffer);
    if (oldIndexBuffer) glContext.deleteBuffer(oldIndexBuffer);
  }

  function farBucketVisibility(bucket, tanX, tanY) {
    const dx = bucket.centerX - camera.x;
    const dy = bucket.centerY - camera.y;
    const dz = bucket.centerZ - camera.z;
    const yawCos = Math.cos(camera.yaw);
    const yawSin = Math.sin(camera.yaw);
    const pitchCos = Math.cos(camera.pitch);
    const pitchSin = Math.sin(camera.pitch);
    const x1 = dx * yawCos - dz * yawSin;
    const z1 = dx * yawSin + dz * yawCos;
    const y2 = dy * pitchCos - z1 * pitchSin;
    const z2 = dy * pitchSin + z1 * pitchCos;
    const radius = bucket.radius;
    const visible = z2 + radius >= NEAR_PLANE
      && Math.abs(x1) <= Math.max(0, z2) * tanX + radius
      && Math.abs(y2) <= Math.max(0, z2) * tanY + radius;
    return { visible: visible, depth: z2 };
  }

  function viewDepthAndVisibility(resident, tanX, tanY) {
    const size = resident.tileChunks * 16;
    const centerX = resident.originX + size * 0.5;
    const centerY = (resident.minY + resident.maxY) * 0.5;
    const centerZ = resident.originZ + size * 0.5;
    const radius = Math.hypot(size * 0.7072, (resident.maxY - resident.minY) * 0.5);
    const dx = centerX - camera.x;
    const dy = centerY - camera.y;
    const dz = centerZ - camera.z;
    const yawCos = Math.cos(camera.yaw);
    const yawSin = Math.sin(camera.yaw);
    const pitchCos = Math.cos(camera.pitch);
    const pitchSin = Math.sin(camera.pitch);
    const x1 = dx * yawCos - dz * yawSin;
    const z1 = dx * yawSin + dz * yawCos;
    const y2 = dy * pitchCos - z1 * pitchSin;
    const z2 = dy * pitchSin + z1 * pitchCos;
    const visible = z2 + radius >= NEAR_PLANE
      && Math.abs(x1) <= Math.max(0, z2) * tanX + radius
      && Math.abs(y2) <= Math.max(0, z2) * tanY + radius;
    return { visible: visible, depth: z2 };
  }

  renderTerrainWebGl = function () {
    if (!glRenderer) return;
    const now = performance.now();
    if (now - stream.lastTick >= STREAM_TICK_MS) {
      stream.lastTick = now;
      ensureManifest(false).catch(function () { updateStatus('terrain disconnected'); });
      if (queuePrioritiesStale() || stream.queueDirty) rebuildQueue();
      pumpRequests();
      updateSceneStatus();
    }
    let uploaded = 0;
    const uploadStart = performance.now();
    for (let upload = 0; upload < UPLOADS_PER_TICK && stream.pendingUploads.length > 0
        && performance.now() - uploadStart < UPLOAD_BUDGET_MS; upload++) {
      processOneUpload();
      uploaded++;
    }
    // Rebuild a few dirty mega buckets per frame (merged far-layer geometry).
    let bucketRebuilds = 0;
    for (const bucket of stream.farBuckets.values()) {
      if (bucket.dirty && bucketRebuilds < 4) {
        rebuildFarBucket(bucket);
        bucketRebuilds++;
      }
    }
    if (uploaded > 0) {
      countCoarseCoverage();
      updateSceneStatus();
    }
    // Re-prioritizing sorts every descriptor, so while tiles stream in it runs at most
    // once per 80 ms (immediately when the fetch queue ran dry) instead of per upload.
    // Rotation alone never changes distance-based LOD targets (only the small forward
    // bias), so skip the O(N log N) resort while the camera just spins in place.
    if (stream.queueDirty && (stream.queue.length === 0
        || (now - stream.lastRebuild >= 80 && queuePrioritiesStale())
        || now - stream.lastRebuild >= 1000)) {
      rebuildQueue();
      pumpRequests();
    }

    const glContext = glRenderer.gl;
    const dpr = window.devicePixelRatio || 1;
    const sceneWidth = Math.max(320, canvas.clientWidth);
    const sceneHeight = canvas.clientHeight;
    glContext.viewport(0, 0, Math.floor(sceneWidth * dpr), Math.floor(sceneHeight * dpr));
    glContext.disable(glContext.CULL_FACE);
    glContext.enable(glContext.DEPTH_TEST);
    glContext.depthFunc(glContext.LEQUAL);
    glContext.clearColor(0.031, 0.043, 0.063, 1.0);
    glContext.clear(glContext.COLOR_BUFFER_BIT | glContext.DEPTH_BUFFER_BIT);
    // Both fine residents AND coarse mega buckets carry geometry; checking only
    // residents blanks the whole terrain once every visible tile has coarsened
    // into buckets (high-altitude flight) — the classic "terrain vanished" bug.
    if (stream.resident.size === 0 && stream.farBuckets.size === 0) return;
    // Per-LOD polygon offset: finer tiles are pulled towards the camera so a refined
    // tile always wins the depth test against the coarse surface it replaces at shared
    // boundaries (insurance against residual coarse/fine overlap flicker).
    glContext.enable(glContext.POLYGON_OFFSET_FILL);

    const renderer = initTileProgram();
    const focal = sceneFocal(sceneWidth);
    const tanX = sceneWidth / (2 * focal);
    const tanY = sceneHeight / (2 * focal);
    const visible = [];
    for (const resident of stream.resident.values()) {
      if (resident.indexCount === 0) continue;
      const visibility = viewDepthAndVisibility(resident, tanX, tanY);
      if (visibility.visible) {
        resident.lastVisible = now;
        visible.push({ resident: resident, depth: visibility.depth });
      }
    }
    // Mega buckets replace thousands of individual coarse-tile draw calls.
    for (const bucket of stream.farBuckets.values()) {
      if (!bucket.vertexBuffer || !bucket.indexBuffer) continue;
      const visibility = farBucketVisibility(bucket, tanX, tanY);
      if (visibility.visible) {
        visible.push({ bucket: bucket, depth: visibility.depth });
      }
    }
    visible.sort(function (a, b) { return a.depth - b.depth; });

    glContext.useProgram(renderer.program);
    glContext.enableVertexAttribArray(renderer.positionLoc);
    glContext.enableVertexAttribArray(renderer.colorLoc);
    glContext.uniform3f(renderer.cameraLoc, camera.x, camera.y, camera.z);
    glContext.uniform2f(renderer.yawLoc, Math.cos(camera.yaw), Math.sin(camera.yaw));
    glContext.uniform2f(renderer.pitchLoc, Math.cos(camera.pitch), Math.sin(camera.pitch));
    glContext.uniform2f(renderer.scaleLoc, 2.0 * focal / sceneWidth, 2.0 * focal / sceneHeight);
    glContext.uniform1f(renderer.nearLoc, NEAR_PLANE);
    glContext.uniform1f(renderer.farLoc, 200000.0);

    glContext.uniform1f(renderer.yOffsetLoc, 0.12);

    let triangles = 0;
    let drawnTiles = 0;
    for (const item of visible) {
      if (item.bucket) {
        const bucket = item.bucket;
        glContext.polygonOffset(0, 0);
        glContext.bindBuffer(glContext.ARRAY_BUFFER, bucket.vertexBuffer);
        glContext.vertexAttribPointer(renderer.positionLoc, 3, glContext.FLOAT, false, 12, 0);
        glContext.bindBuffer(glContext.ARRAY_BUFFER, bucket.colorBuffer);
        glContext.vertexAttribPointer(renderer.colorLoc, 4, glContext.UNSIGNED_BYTE, true, 4, 0);
        glContext.bindBuffer(glContext.ELEMENT_ARRAY_BUFFER, bucket.indexBuffer);
        glContext.uniform2f(renderer.originLoc, 0, 0);
        glContext.uniform1f(renderer.positionScaleLoc, 1.0);
        const count = bucket.indexCountTotal || 0;
        glContext.drawElements(glContext.TRIANGLES, count, glContext.UNSIGNED_INT, 0);
        triangles += count / 3;
        drawnTiles += bucket.tiles.size;
      } else {
        const resident = item.resident;
        const lodOffset = resident.lod - COARSEST_LOD;
        glContext.polygonOffset(lodOffset, lodOffset * 2);
        glContext.bindBuffer(glContext.ARRAY_BUFFER, resident.vertexBuffer);
        glContext.vertexAttribPointer(renderer.positionLoc, 3, glContext.SHORT, false, 12, 0);
        glContext.vertexAttribPointer(renderer.colorLoc, 4, glContext.UNSIGNED_BYTE, true, 12, 6);
        glContext.bindBuffer(glContext.ELEMENT_ARRAY_BUFFER, resident.indexBuffer);
        glContext.uniform2f(renderer.originLoc, resident.originX, resident.originZ);
        glContext.uniform1f(renderer.positionScaleLoc, resident.scale);
        glContext.drawElements(glContext.TRIANGLES, resident.indexCount, glContext.UNSIGNED_INT, 0);
        triangles += resident.indexCount / 3;
        drawnTiles++;
      }
    }
    glContext.polygonOffset(0, 0);
    glContext.disable(glContext.POLYGON_OFFSET_FILL);
    stream.visibleTiles = drawnTiles;
    stream.drawnTriangles = triangles;
    if (triangles > 0 && stream.firstDraw === null) {
      stream.firstDraw = Math.round(performance.now() - stream.startedAt);
      rebuildQueue();
      pumpRequests();
      if (stream.manifest.partial) scheduleTerrainSync(true);
      updateSceneStatus();
    }
  };

  scheduleTerrainSync = function (force) {
    if (document.hidden) return;
    ensureManifest(!!force)
      .catch(function (error) {
        console.error('terrain streaming failed:', error);
        updateStatus('terrain disconnected');
      });
  };

  syncVisualTerrain = function () {
    return ensureManifest(true);
  };

  loadTerrainMesh = function () {
    return ensureManifest(true);
  };

  updateSceneStatus = function (extra) {
    if (!lastSnapshot) {
      updateStatus('connecting');
      return;
    }
    const total = stream.descriptors.size;
    const gpuMiB = stream.gpuBytes / (1024 * 1024);
    // Terrain diagnostics: empty manifest / fetch failures / manifest errors are all
    // distinct failure modes that used to look identical ("terrain won't load").
    let terrainDiag = '';
    if (stream.manifestError) {
      terrainDiag = ' manifestErr=' + stream.manifestError;
    } else if (total === 0) {
      terrainDiag = ' manifest=EMPTY';
    } else if (stream.tileFailures > 0) {
      terrainDiag = ' tileFails=' + stream.tileFailures + '(' + stream.lastTileError + ')';
    }
    updateStatus((glRenderer ? 'gl=on' : ('gl=OFF(cpu)'
        + (typeof glInitError !== 'undefined' && glInitError ? ':' + glInitError : ''))) + ' v' + lastWorldVersion
      + ' entities=' + lastSnapshot.entities.length
      + ' terrain=' + stream.loadedCoarse + '/' + total
      + (stream.firstDraw === null ? '' : ' firstDraw=' + stream.firstDraw + 'ms')
      + ' visible=' + stream.visibleTiles
      + ' tris=' + stream.drawnTriangles
      + ' gpu=' + gpuMiB.toFixed(1) + 'MiB'
      + terrainDiag
      + (extra || '')
      + ' players=' + ((lastSnapshot.players || []).length));
  };

  if (typeof document.createElement === 'function' && document.body && document.body.appendChild) {
    const panel = document.createElement('details');
    panel.style.cssText = 'position:fixed;right:12px;bottom:36px;z-index:10;background:#101b22e8;color:#bceadb;padding:7px 10px;font:12px monospace';
    const title = document.createElement('summary');
    title.textContent = 'Terrain';
    const info = document.createElement('pre');
    panel.appendChild(title);
    panel.appendChild(info);
    document.body.appendChild(panel);
    let busy = false;
    const refresh = async function () {
      if (busy || !panel.open || document.hidden) return;
      busy = true;
      try {
        const r = await fetch('/api/terrain/diagnostics?world=' + encodeURIComponent(worldEl.value || 'main'));
        const d = await r.json();
        const mib = n => (n / 1048576).toFixed(1);
        info.textContent = !d.budget ? 'Legacy terrain' : [
          'Scan   ' + d.scanned + '/' + d.total + '   baked ' + d.baked,
          'Disk   ' + mib(d.disk) + ' MiB',
          'Cache  ' + mib(d.bytes) + '/' + mib(d.budget) + ' MiB',
          'Hits   ' + (100*d.hits/Math.max(1,d.hits+d.misses)).toFixed(1) + '%   misses ' + d.misses,
          'Load   ' + (d.loadNanos/Math.max(1,d.loads)/1e6).toFixed(2) + ' ms   pending ' + d.queued,
          'Dirty  ' + d.dirty + '   errors ' + d.errors
        ].join('\n');
      } catch (_) { info.textContent = 'Unavailable'; }
      finally { busy = false; }
    };
    panel.addEventListener('toggle', refresh);
    window.setInterval(refresh, 1500);
  }
  window.addEventListener('beforeunload', resetStream);
  resetStream();
  scheduleTerrainSync(true);
})();
