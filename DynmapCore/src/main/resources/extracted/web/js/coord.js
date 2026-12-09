import {Control} from './vendor/leaflet/src/Leaflet.js';
import {element} from './dom.js';

export default class Coord extends Control {
	#dynmap;
	#configuration;
	#value = element('span', {className: 'coord-control-value'});
	#region = element('span', {className: 'coord-control-value'});
	#chunk = element('span', {className: 'coord-control-value'});

	constructor(dynmap, configuration) {
		super({position: 'topleft'});
		this.#dynmap = dynmap;
		this.#configuration = configuration;
		this.addTo(dynmap.map);
	}

	onAdd() {
		const configuration = this.#configuration;
		const container = element('div', {
			className: configuration.hidey ? 'coord-control coord-control-noy' : 'coord-control'
		}, element('span', {
			className: 'coord-control-label',
			textContent: (configuration.label || 'x,y,z') + ': '
		}), element('br'), this.#value);

		if (configuration['show-mcr']) container.append(element('br'), this.#region);
		if (configuration['show-chunk']) container.append(element('br'), this.#chunk);
		this.#reset();
		return container;
	}

	getEvents() {
		return {pointermove: this.#show, pointerout: this.#reset};
	}

	#show(event) {
		const dynmap = this.#dynmap;
		const location = dynmap.getProjection().fromLatLngToLocation(event.latlng, dynmap.world.sealevel + 1);
		const {x, y, z} = location;
		this.#value.textContent = this.#configuration.hidey
			? `${Math.round(x)},${Math.round(z)}`
			: `${Math.round(x)},${y},${Math.round(z)}`;
		this.#region.textContent = `r.${Math.floor(x / 512)}.${Math.floor(z / 512)}.mca`;
		this.#chunk.textContent = `Chunk: ${Math.floor(x / 16)},${Math.floor(z / 16)}`;
	}

	#reset() {
		this.#value.textContent = this.#configuration.hidey ? '---,---' : '---,---,---';
		this.#region.textContent = '--------';
		this.#chunk.textContent = 'Chunk: ---,---';
	}
}
