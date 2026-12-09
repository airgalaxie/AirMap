import {DivIcon, Marker} from './vendor/leaflet/src/Leaflet.js';

class CustomIcon extends DivIcon {
	static defaultOptions = {
		elementCreator: () => document.createElement('div'),
		shadowCreator: () => null,
		className: ''
	};

	createIcon() {
		const icon = this.options.elementCreator();
		icon.classList.add('leaflet-marker-icon');
		return icon;
	}

	createShadow() {
		return this.options.shadowCreator() ?? null;
	}
}

export class CustomMarker extends Marker {
	constructor(latlng, options) {
		super(latlng, {...options, icon: new CustomIcon(options)});
	}
}
