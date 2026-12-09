import {createListSection} from './sidebarutils.js';
import {concatURL} from './dynmaputils.js';
import {element} from './dom.js';
export default class Sidebarmarkers {
	constructor(dynmap, configuration) {
		var cfg = Object.assign({
			title: 'Markers (current world)'
		}, configuration);

		this.markersSection = null;
		this.markersList = null;

		var me = this;

		dynmap.on("markersupdated", (markersets) => {
			updateMarkers(markersets);
		});

		if (Object.keys(dynmap.markerSets).length) {
			updateMarkers(dynmap.markerSets);
		}

		function initSection() {
			me.markersSection = createListSection(cfg.title);
			me.markersList = me.markersSection.content;
			me.markersList.classList.add('markerslist');
			dynmap.sidebarPanel.querySelector('fieldset').after(me.markersSection.section);
			dynmap.sidebarSections.push(me.markersSection);
		}

		function updateMarkers(markersets) {
			if (me.markersList == null) {
				initSection();
			}

			me.markersList.replaceChildren();
			var sets = [];

			Object.entries(markersets ?? {}).forEach(([key, set]) => {
				if (!set.markers || Object.keys(set.markers).length === 0) {
					return;
				}

				var markers = element("ul", {className: 'sublist'});

				Object.entries(set.markers ?? {}).forEach(([key, marker]) => {
					var title = marker.label + ' (' + marker.x + ',' + marker.y + ',' + marker.z + ')';
					var imgURL = concatURL(dynmap.options.url.markers, '_markers_/'+marker.icon+'.png');

					markers.append(element("li", {
						className: 'marker item',
						onclick: function() {
							dynmap.panToLocation({
								world: dynmap.world,
								x: marker.x,
								y: marker.y,
								z: marker.z
							});
						}
					},
						element("a", {title: title, href: '#', style: { backgroundImage: 'url(' + imgURL + ')' }, textContent: title})
					));
				});

				sets.push(element("li", {className: 'markerset subsection'},
					element("span", {textContent: set.label}),
					markers
				)
				);
			});

			me.markersList.append(...sets);
			dynmap.updateSidebarHeight();
		}
	}
}
