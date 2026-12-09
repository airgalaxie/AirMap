import {Popup} from './vendor/leaflet/src/Leaflet.js';
import {chat_encoder} from './minecraft.js';
import {element} from './dom.js';
export default class Chatballoon {
	constructor(dynmap, configuration) {
		var me = this;

		if(dynmap.getBoolParameterByName("hidechat"))
			return;

		me.chatpopups = {};
		dynmap.on("playerupdated", (player) => {
			var popup = me.chatpopups[player.account];
			if (popup) {
				var markerPosition = dynmap.getProjection().fromLocationToLatLng(player.location);
				popup.layer.setLatLng(markerPosition);
			}
		});
		dynmap.on("worldchanged", () => {
			Object.entries(me.chatpopups ?? {}).forEach(([name, popup]) => {
				popup.close();
			});
		});
		dynmap.on("chat", (message) => {
			if (message.source != 'player') {
				return;
			}
			var player = dynmap.players[message.account];
			if (!player)
				return;
			if (dynmap.world !== player.location.world) {
				return;
			}
			var popupPosition = dynmap.getProjection().fromLocationToLatLng(player.location);
			var popup = me.chatpopups[message.account];
			if (!popup) {
				me.chatpopups[message.account] = popup = {
					layer: new Popup({autoPan: configuration.focuschatballoons, closeButton: false}),
					content: element("div", {className: 'balloonmessages'})
				};
				popup.layer.setContent(popup.content.innerHTML);

				popup.close = function() {
					if (popup.timeout) { window.clearTimeout(popup.timeout); }
					dynmap.map.removeLayer(popup.layer);
					delete me.chatpopups[message.account];
				};

				popup.layer.setLatLng(popupPosition);
				dynmap.map.addLayer(popup.layer);
			}

			// Add line to balloon.
			popup.content.append(element("div", {className: 'balloonmessage', textContent: chat_encoder(dynmap, message)}));

			// Remove older lines when too many messages are shown.
			var children = Array.from(popup.content.children);
			if (children.length > 5) {
				children[0].remove();
			}

			popup.layer.setContent(popup.content.innerHTML);

			if (popup.timeout) { window.clearTimeout(popup.timeout); }
			popup.timeout = window.setTimeout(function() {
				popup.close();
			}, 8000);

			if (configuration.focuschatballoons) {
				dynmap.panToLatLng(popupPosition);
			}
		});
	}
}
