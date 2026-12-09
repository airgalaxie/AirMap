import {LayerGroup} from './vendor/leaflet/src/Leaflet.js';
import {CustomMarker} from './custommarker.js';
import {getMinecraftHead} from './minecraft.js';
import {element, htmlFragment, mountElement} from './dom.js';
export default class Playermarkers {
	constructor(dynmap, configuration) {
		dynmap.on("playeradded", (player) => {
			// Create the player-marker.
			var markerPosition = dynmap.getProjection().fromLocationToLatLng(player.location);
			player.marker = new CustomMarker(markerPosition, { elementCreator: function() {
				var div = document.createElement('div');
				var playerImage;

				var markerPosition = dynmap.getProjection().fromLocationToLatLng(player.location);
				player.marker.setLatLng(markerPosition);

				// Only show player faces if canvas supported
				if(dynmap.canvassupport == false)
					configuration.showplayerfaces = false;

				div.classList.add('Marker');
				div.classList.add('playerMarker');
				div.append(playerImage = element("img", {
						className: configuration.smallplayerfaces?'playerIconSm':(configuration.largeplayerfaces?'playerIconLg':'playerIcon'),
						src: 'images/player.png'
					}));
				div.append(player.namefield = element("span", {
						className: configuration.smallplayerfaces?'playerNameSm':(configuration.largeplayerfaces?'playerNameLg':'playerName')
					},
						htmlFragment(player.name)
					));

				if (configuration.showplayerfaces) {
					if(configuration.smallplayerfaces) {
						getMinecraftHead(dynmap, player.account, 16, function(head) {
							head.classList.add('playerIconSm');
							div.prepend(head);
							playerImage.remove();
						});
					}
					else if(configuration.largeplayerfaces) {
						getMinecraftHead(dynmap, player.account, 32, function(head) {
							head.classList.add('playerIconLg');
							div.prepend(head);
							playerImage.remove();
						});
					}
					else if(configuration.showplayerbody) {
						getMinecraftHead(dynmap, player.account, 'body', function(head) {
							head.classList.add('playerIcon');
							div.prepend(head);
							playerImage.remove();
						});
					}
					else {
						getMinecraftHead(dynmap, player.account, 32, function(head) {
							head.classList.add('playerIcon');
							div.prepend(head);
							playerImage.remove();
						});
					}
				}
				if (configuration.showplayerhealth) {
					player.healthContainer = mountElement(div, element("div", {
						className: configuration.smallplayerfaces?'healthContainerSm':(configuration.largeplayerfaces?'healthContainerLg':'healthContainer')
					}));
					if (player.health !== undefined && player.armor !== undefined) {
						player.healthBar = element("div", {className: 'playerHealth', style: {['width']: Math.ceil(player.health*2.5) + 'px'}});
						player.armorBar = element("div", {className: 'playerArmor', style: {['width']: Math.ceil(player.armor*2.5) + 'px'}});

						player.healthContainer.append(element("div", {className: 'playerHealthBackground'},
							player.healthBar
						));
						player.healthContainer.append(element("div", {className: 'playerArmorBackground'},
							player.armorBar
						));
					} else {
						player.healthContainer.style.setProperty('display', 'none');
					}
				}
				else {
					player.namefield.classList.add('playerNameNoHealth');
				}

				return div;
			}});
			if(dynmap.world === player.location.world)
				dynmap.playermarkergroup.addLayer(player.marker);
		});
		dynmap.on("playerremoved", (player) => {
			// Remove the marker.
			dynmap.playermarkergroup.removeLayer(player.marker);
		});
		dynmap.on("playerupdated", (player) => {
			if(dynmap.world === player.location.world) {
				// Add if needed
				dynmap.playermarkergroup.addLayer(player.marker);
				// Update the marker.
				var markerPosition = dynmap.getProjection().fromLocationToLatLng(player.location);
				player.marker.setLatLng(markerPosition);
				// Update health
				if (configuration.showplayerhealth && player.healthContainer) {
					if (player.health !== undefined && player.armor !== undefined) {
						player.healthContainer.style.setProperty('display', 'block');
						player.healthBar.style.setProperty('width', Math.ceil(player.health*2.5) + 'px');
						player.armorBar.style.setProperty('width', Math.ceil(player.armor*2.5) + 'px');
					} else {
						player.healthContainer.style.setProperty('display', 'none');
					}
				}
			} else {
				dynmap.playermarkergroup.removeLayer(player.marker);
			}
			if (player.namefield && (player.namefield.innerHTML != player.name)) {
			    player.namefield.innerHTML = player.name;
			}
		});
	    // Remove marker on start of map change
		dynmap.on("mapchanging", () => {
			var name;
			for(name in dynmap.players) {
				var player = dynmap.players[name];
				// Turn off marker - let update turn it back on
				dynmap.playermarkergroup.removeLayer(player.marker);
			}
		});
	    // Remove marker on start of map change
		dynmap.on("mapchanging", () => {
			var name;
			for(name in dynmap.players) {
				var player = dynmap.players[name];
				dynmap.playermarkergroup.removeLayer(player.marker);
			}
		});
	    // Add markers back on end of map change
		dynmap.on("mapchanged", () => {
			var name;
			for(name in dynmap.players) {
				var player = dynmap.players[name];
				if(dynmap.world === player.location.world) {
					dynmap.playermarkergroup.addLayer(player.marker);
					var markerPosition = dynmap.getProjection().fromLocationToLatLng(player.location);
					player.marker.setLatLng(markerPosition);
				}
			}
		});

		dynmap.playermarkergroup = new LayerGroup();
		if(!configuration.hidebydefault)
			dynmap.map.addLayer(dynmap.playermarkergroup);
		dynmap.addToLayerSelector(dynmap.playermarkergroup, configuration.label || 'Players', configuration.layerprio || 0);
	}
}
