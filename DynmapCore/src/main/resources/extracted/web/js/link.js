import {Control, DomEvent} from './vendor/leaflet/src/Leaflet.js';
import {element} from './dom.js';

export default class Link extends Control {
	#dynmap;

	constructor(dynmap) {
		super({position: 'bottomleft'});
		this.#dynmap = dynmap;
		this.addTo(dynmap.map);
	}

	onAdd() {
		const link = element('a', {href: '#', title: 'Link', className: 'dynmap-link-button'});
		const updateHref = () => { link.href = this.#dynmap.getLink(); };
		link.addEventListener('pointerenter', updateHref);
		link.addEventListener('focus', updateHref);
		link.addEventListener('click', updateHref);
		DomEvent.disableClickPropagation(link);
		return element('div', {className: 'dynmap-link'}, link);
	}
}
