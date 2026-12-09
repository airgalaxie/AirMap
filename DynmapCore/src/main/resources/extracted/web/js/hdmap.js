import {LatLng} from './vendor/leaflet/src/Leaflet.js';
import {DynmapTileLayer} from './dynmaputils.js';

class HDProjection {
	constructor(options) {
		this.options = options;
	}

	fromLocationToLatLng(location) {
		const wtp = this.options.worldtomap;
		const lat = wtp[3] * location.x + wtp[4] * location.y + wtp[5] * location.z;
		const lng = wtp[0] * location.x + wtp[1] * location.y + wtp[2] * location.z;
		return new LatLng(
			-(((128 << this.options.tilescale) - lat) / (1 << this.options.mapzoomout)),
			lng / (1 << this.options.mapzoomout),
			location.y
		);
	}

	fromLatLngToLocation(latlon, y) {
		const ptw = this.options.maptoworld;
		const lat = (128 << this.options.tilescale) + latlon.lat * (1 << this.options.mapzoomout);
		const lng = latlon.lng * (1 << this.options.mapzoomout);
		const x = ptw[0] * lng + ptw[1] * lat + ptw[2] * y;
		const z = ptw[6] * lng + ptw[7] * lat + ptw[8] * y;
		return {x, y, z};
	}
}

export class HDMapType extends DynmapTileLayer {
	static defaultOptions = {
		minZoom: 0,
		errorTileUrl: 'images/blank.png',
		zoomReverse: true
	};

	constructor(options) {
		super({
			...options,
			maxZoom: options.mapzoomin + options.mapzoomout,
			maxNativeZoom: options.mapzoomout,
			tileSize: 128 << (options.tilescale || 0)
		});
		this.projection = new HDProjection(this.options);
	}

	getTileName(coords) {
		const {prefix, nightday, scaledx, x, y, zoom, fmt} = this.getTileInfo(coords);
		return `${prefix}${nightday}/${scaledx}_${-y >> 5}/${zoom}${x}_${-y}.${fmt}`;
	}

	zoomprefix(amount) {
		return 'zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz'.slice(0, amount) + (amount === 0 ? '' : '_');
	}
}
