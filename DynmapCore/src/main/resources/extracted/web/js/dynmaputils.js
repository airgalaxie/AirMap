import {LayersControl, TileLayer} from './vendor/leaflet/src/Leaflet.js';

export class DynmapLayerControl extends LayersControl {
	constructor(collapsed) {
		const positions = new WeakMap();
		super({}, {}, {
			position: 'topleft',
			collapsed,
			sortLayers: true,
			sortFunction: (left, right) => positions.get(left) - positions.get(right)
		});
		this.positions = positions;
	}

	addOverlay(layer, name, position) {
		this.positions.set(layer, position);
		return super.addOverlay(layer, name);
	}
}

export class DynmapTileLayer extends TileLayer {
	#namedTiles = new Map();
	#entries = new WeakMap();
	#queue = new Set();
	#loading = new Set();
	#scheduled = false;

	constructor(options) {
		super('', options);
		this.on('tileunload tileabort', ({tile}) => this.#discard(tile));
	}

	createTile(coords, done) {
		const tile = document.createElement('img');
		tile.alt = '';
		tile.setAttribute('role', 'presentation');
		if (this.options.crossOrigin || this.options.crossOrigin === '') {
			tile.crossOrigin = this.options.crossOrigin === true ? '' : this.options.crossOrigin;
		}
		if (typeof this.options.referrerPolicy === 'string') {
			tile.referrerPolicy = this.options.referrerPolicy;
		}
		const name = this.getTileName(coords);
		const entry = {tile, name, url: this.#tileUrl(name), done};
		this.#entries.set(tile, entry);
		let entries = this.#namedTiles.get(name);
		if (!entries) {
			entries = new Set();
			this.#namedTiles.set(name, entries);
		}
		entries.add(entry);
		tile.addEventListener('load', () => this.#complete(entry));
		tile.addEventListener('error', event => this.#complete(entry, event));
		this.#queue.add(entry);
		this.#load();
		return tile;
	}

	#discard(tile) {
		const entry = this.#entries.get(tile);
		if (!entry) return;
		const entries = this.#namedTiles.get(entry.name);
		entries.delete(entry);
		if (!entries.size) this.#namedTiles.delete(entry.name);
		this.#entries.delete(tile);
		this.#queue.delete(entry);
		this.#loading.delete(entry);
		this.#scheduleLoad();
	}

	#scheduleLoad() {
		if (this.#scheduled) return;
		this.#scheduled = true;
		queueMicrotask(() => {
			this.#scheduled = false;
			this.#load();
		});
	}

	#load() {
		for (const entry of this.#queue) {
			if (this.#loading.size >= 5) break;
			if (this.#loading.has(entry)) continue;
			this.#queue.delete(entry);
			this.#loading.add(entry);
			entry.tile.src = entry.url;
		}
	}

	#complete(entry, error) {
		if (!this.#loading.delete(entry)) return;
		const {tile, done} = entry;
		if (error && this.options.errorTileUrl && !this.#queue.has(entry)) {
			tile.src = this.options.errorTileUrl;
		}
		entry.done = null;
		done?.(error ?? null, tile);
		this.#scheduleLoad();
	}

	#tileUrl(name, timestamp = this.options.dynmap.inittime) {
		const url = this.options.dynmap.getTileUrl(name);
		if (timestamp === undefined) return url;
		return url + (url.includes('?') ? '&' : '?') + 'timestamp=' + timestamp;
	}

	updateNamedTile(name, timestamp) {
		const entries = this.#namedTiles.get(name);
		if (!entries) return;
		const url = this.#tileUrl(name, timestamp);
		for (const entry of entries) {
			entry.url = url;
			this.#queue.add(entry);
		}
		this.#load();
	}

	getProjection() {
		return this.projection;
	}

	getTileInfo(coords) {
		const invertedZoom = this._getZoomForUrl(coords.z);
		const zoomoutlevel = Math.max(0, invertedZoom - this.options.mapzoomin);
		const scale = 1 << zoomoutlevel;
		const x = scale * coords.x;
		const y = scale * coords.y;
		return {
			prefix: this.options.prefix,
			nightday: this.options.nightandday && this.options.dynmap.serverday ? '_day' : '',
			scaledx: x >> 5,
			scaledy: y >> 5,
			zoom: this.zoomprefix(zoomoutlevel),
			x,
			y,
			fmt: this.options['image-format'] || 'png'
		};
	}
}

export function swtch(value, options, fallback = () => {}) {
	return (Object.hasOwn(options, value) ? options[value] : fallback)(value);
}

export class Location {
	constructor(world, x, y, z) {
		Object.assign(this, {world, x, y, z});
	}
}

export function concatURL(base, addition) {
	// PHP storage URLs receive the legacy escaped path in a query parameter.
	return base.includes('?') ? base + escape(addition) : base + addition;
}
