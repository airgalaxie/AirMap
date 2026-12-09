import {LatLng} from './vendor/leaflet/src/Leaflet.js';
import {CustomMarker} from './custommarker.js';
import {element} from './dom.js';
export default class Projectiontest {
	constructor(dynmap, configuration) {
		var marker = new CustomMarker(new LatLng(0, 0), {
			elementCreator: function() {
				var div = document.createElement('div');
				var textContainer;
				Object.assign(div.style, {margin: '10px 10px 10px 10px'});
				div.append(textContainer = element("span", {style: {'white-space': 'pre'}, textContent: ''}));
				marker.setText = function(text) {
					textContainer.textContent = text;
				};
				return div;
			}
		});
		dynmap.map.addLayer(marker);

		dynmap.map.on('pointermove', function(event) {
			marker.setLatLng(event.latlng);
			if (marker.setText) {
				marker.setText('LatLng: (' + event.latlng.lat + ',' + event.latlng.lng + ')\n'+
						       'LayerPoint: (' + event.layerPoint.x + ',' + event.layerPoint.y + ')\n'+
						       'World: (?,?,?)'
						);
			}
		});
	}
}
