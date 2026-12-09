import {Control} from './vendor/leaflet/src/Leaflet.js';
import {element} from './dom.js';

export default class Logo extends Control {
	#configuration;

	constructor(dynmap, configuration) {
		const positions = {
			'top-left': 'topleft',
			'top-right': 'topright',
			'bottom-left': 'bottomleft'
		};
		super({position: positions[configuration.position] ?? 'bottomright'});
		this.#configuration = configuration;

		const map = dynmap.map;
		map.options.attributionControl = false;
		if (map.attributionControl) {
			map.removeControl(map.attributionControl);
			map.attributionControl = null;
		}
		this.addTo(map);
	}

	onAdd() {
		const {linkurl, logourl, text} = this.#configuration;
		const content = logourl ? element('img', {src: logourl, alt: text}) : text ?? '';
		return element('div', {className: 'leaflet-control-attribution'},
			linkurl ? element('a', {href: linkurl}, content) : content);
	}
}
