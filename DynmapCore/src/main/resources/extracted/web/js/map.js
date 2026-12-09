import {element, mountElement, outerHeight, contentHeight, setHeight, htmlFragment} from './dom.js';
import {requestJson} from './http.js';
import {LatLng, LeafletMap, SimpleCRS} from './vendor/leaflet/src/Leaflet.js';
import {DynmapLayerControl, Location, swtch} from './dynmaputils.js';
import {HDMapType} from './hdmap.js';
import {createListSection} from './sidebarutils.js';
import {getMinecraftHead} from './minecraft.js';
import {dynmapversion} from './version.js';

const builtinComponents = new Set([
	'chat', 'chatballoon', 'chatbox', 'coord', 'digitalclock', 'inactive',
	'link', 'logo', 'markers', 'playermarkers', 'projectiontest', 'regions',
	'sidebarmarkers', 'testcomponent', 'timeofdayclock'
]);

export class DynMap extends EventTarget {
	components = [];
	worlds = {};
	registeredTiles = [];
	players = {};
	lasttimestamp = new Date().getTime();
	reqid = 0;
	servertime = 0;
	serverday = false;
	inittime = new Date().getTime();
	followingPlayer = '';
	initfollow = null;
	missedupdates = 0;
	maxcount = -1;
	currentcount = 0;
	sidebar = null;
	sidebarPanel = null;
	playerlist = null;
	playerfield = null;
	layercontrol = undefined;
	sidebarSections = [];
	nogui = false;
	nocompass = false;
	layersetlist = [];
	markerSets = {};

	constructor(options) {
		super();
		var me = this;
		if(me.checkForSavedURL())
			return;
		me.options = options;
		requestJson(me.formatUrl("configuration", { timestamp: me.lasttimestamp }), function(configuration) {
			if (!configuration) {
				alert('Could not retrieve configuration: empty response');
			} else if(configuration.error) {
				alert(configuration.error);
			}
			else {
				me.configure(configuration);
				me.initialize();
			}
		}, function(status, statusMessage) {
			alert('Could not retrieve configuration: ' + statusMessage);
		});
	}

	on(type, callback) {
		this.addEventListener(type, event => callback(event.detail));
	}

	emit(type, detail) {
		this.dispatchEvent(new CustomEvent(type, {detail}));
	}

	formatUrl(name, options) {
		var url = this.options.url[name];
		Object.entries(options ?? {}).forEach(([n, v]) => {
			url = url.replace("{" + n + "}", encodeURIComponent(v));
		});
		return url;
	}

	configure(configuration) {
		var me = this;
		Object.assign(me.options, configuration);

		(me.options.worlds ?? []).forEach((worldentry, index) => {
			var world = me.worlds[worldentry.name] = Object.assign({}, worldentry, {
				maps: {}
			});

			(worldentry.maps ?? []).forEach((mapentry, index) => {
				var map = Object.assign({}, mapentry, {
					world: world,
					dynmap: me
				});
				if (mapentry.type !== 'HDMapType') {
					throw new Error('Unsupported map type: ' + mapentry.type);
				}
				map = world.maps[mapentry.name] = new HDMapType(map);
				if(me.options.defaultmap && me.options.defaultmap == mapentry.name)
					world.defaultmap = map;
				world.defaultmap = world.defaultmap || map;
			});
			me.defaultworld = me.defaultworld || world;
		});
		var urlarg = me.getParameterByName('worldname');
		if(urlarg == "")
			urlarg = me.options.defaultworld || "";
		if(urlarg != "") {
		    me.defaultworld = me.worlds[urlarg] || me.defaultworld;
		}
		urlarg = me.getParameterByName('mapname');
		if(urlarg != "") {
			me.defaultworld.defaultmap = me.defaultworld.maps[urlarg] || me.defaultworld.defaultmap;
		}
		urlarg = me.getIntParameterByName('x');
		if(urlarg != null)
			me.defaultworld.center.x = urlarg;
		urlarg = me.getIntParameterByName('y');
		if(urlarg != null)
			me.defaultworld.center.y = urlarg;
		urlarg = me.getIntParameterByName('z');
		if(urlarg != null)
			me.defaultworld.center.z = urlarg;
		urlarg = me.getParameterByName('nogui');
		if(urlarg != "") {
			me.nogui = (urlarg == 'true');
		}
		urlarg = me.getParameterByName('nocompass');
		if(urlarg != "") {
			me.nocompass = (urlarg == 'true');
		}
	}

	initialize() {
		var me = this;

		// Get a handle to the DOM element which acts as the overall container and apply a class of
		// "dynmap" to it.
		var container = me.options.container;
		container.classList.add('dynmap');

		// Create a new container within the main container which actually holds the map. It needs a
		// class of "map".
		const mapContainer = mountElement(container, element('div', {className: 'map'}));

		// Set the title if the options specify one.
		if(me.options.title)
			document.title = me.options.title;

		// Try to set the default zoom level based on the URL parameter.
		var urlzoom = me.getIntParameterByName('zoom');
		if(urlzoom != null)
			me.options.defaultzoom = urlzoom;

		// Decide whether or not the layer control will be visible based on the URL parameter or
		// or fallback to the options
		var showlayerctl = me.getParameterByName('showlayercontrol');
		if(showlayerctl != "")
			me.options.showlayercontrol = showlayerctl;

		// If we still don't have a default zoom level, force it to be 1
		if(typeof me.options.defaultzoom == 'undefined')
			me.options.defaultzoom = 1;

		// Decide whether we should be following a given player or not based solely on URL parameter.
		var initfollowplayer = me.getParameterByName('playername');
		if(initfollowplayer != "")
			me.initfollow = initfollowplayer;

		// Derive the state of the sidebar based on the URL parameter.
		var sidebaropen = me.getParameterByName('sidebaropened');
		if(sidebaropen == 'false' || sidebaropen == 'true' || sidebaropen == 'pinned')
			me.options.sidebaropened = sidebaropen;

		var map = this.map = new LeafletMap(mapContainer, {
			zoom: me.options.defaultzoom,
			center: new LatLng(0, 0),
			zoomAnimation: true,
			zoomControl: !me.nogui,
			attributionControl: false,
			crs: SimpleCRS,
			worldCopyJump: false
		});

		map.on('zoomend', function() {
			me.emit('zoomchanged');
		});

		// Sidebar
		var panel;
		var sidebar;
		var nopanel = (me.getParameterByName('nopanel') == 'true') || me.nogui;

		var pincls = 'pinned';
		if(me.options.sidebaropened == 'false')
			pincls = '';
		sidebar = me.sidebar = element("div", {className: 'sidebar ' + pincls});

		panel = me.sidebarPanel = mountElement(sidebar, element("div", {className: 'panel'}));

		if(me.options.sidebaropened != 'true') { // false or pinned
			// Pin button.
			panel.append(element("div", {
				className: 'pin',
				onclick: function() {
					sidebar.classList.toggle('pinned');
				}
			}));
		}

		if(!nopanel)
			container.append(sidebar);

		var worldsSection = createListSection(me.options['msg-maptypes']);
		me.worldlist = worldsSection.content;
		me.worldlist.classList.add('worldlist');
		panel.append(worldsSection.section);
		me.sidebarSections.push(worldsSection);

		function getWorldDisplayTitle(world) {
			if(world.title && world.title !== world.name)
				return world.title;

			var vanillaTitles = {
				'minecraft:overworld': 'Overworld',
				'minecraft:the_nether': 'Nether',
				'minecraft:the_end': 'The End'
			};
			if(vanillaTitles[world.name])
				return vanillaTitles[world.name];

			var path = world.name.substring(world.name.indexOf(':') + 1);
			return path.replace(/[_\/-]+/g, ' ')
				.replace(/\b\w/g, function(character) { return character.toUpperCase(); });
		}

        var maplists = {};
		var worldsadded = {};
		Object.entries(me.worlds ?? {}).forEach(([index, world]) => {
			var maplist;
			world.element = element("li", {className: 'world subsection', title: world.name, textContent: getWorldDisplayTitle(world)},
				maplist = element("ul", {className: 'maplist sublist'})
			);
			maplists[world.name] = maplist;
		});

		Object.entries(me.worlds ?? {}).forEach(([index, world]) => {
			var maplist = maplists[world.name];

			Object.entries(world.maps ?? {}).forEach(([mapindex, map]) => {
				//me.map.mapTypes.set(map.world.name + '.' + map.name, map);
				var wname = world.name;
				if(map.options.append_to_world) {
					wname = map.options.append_to_world;
				}
				var mlist = maplists[wname];
				if(!mlist) {
					mlist = maplist;
					wname = world.name;
				}
				if(!worldsadded[wname]) {
					worldsadded[wname] = true;
				}

				var worldName = wname;
				var mapName = mapindex;
				if (worldName.endsWith('_nether') || (worldName == 'DIM-1')) {
				   worldName = 'nether';
				   mapName = (mapindex == 'nether') ? 'surface' : 'flat';
				}
				else if (worldName.endsWith('the_end') || (worldName == 'DIM1')) {
				   worldName = 'the_end';
				   mapName = (mapindex == 'the_end') ? 'surface' : 'flat';
				}
				else {
				    worldName = 'world';
				    mapName = [ 'surface', 'flat', 'biome', 'cave' ].includes(mapindex) ? mapindex : 'flat';
				}
				map.element = mountElement(mlist, element("li", {
					className: 'map item',
					onclick: function() {
						me.selectMap(map);
					}
				},
					element("a", {
						className: 'maptype',
						title: map.options.title,
						href: '#',
						style: { backgroundImage: 'url(' + (map.options.icon || ('images/block_' + worldName + '_' + mapName + '.png')) + ')' },
						textContent: map.options.title
					})
				));
			});
		});
		Object.entries(me.worlds ?? {}).forEach(([index, world]) => {
			if(worldsadded[world.name]) {
				me.worldlist.append(world.element);
			}
		});

		var playersSection = createListSection(me.options['msg-players']);
		me.playerlist = playersSection.content;
		me.playerlist.classList.add('playerlist');
		panel.append(playersSection.section);
		me.playerfield = playersSection.legend;
		me.sidebarSections.push(playersSection);

		function upd() {
			me.updateSidebarHeight();
		}
		window.addEventListener('resize', upd);
		me.on("playeradded", upd);
		me.on("playerremoved", upd);
		upd();

		// The Compass
		if ((!me.nogui) && (!me.nocompass)) {
			var compass = element("div", {className: 'compass'});
			if(matchMedia('(pointer: coarse)').matches)
				compass.classList.add('mobilecompass');

			container.append(compass);
		}

		if(me.options.sidebaropened != 'true') {
			panel.append(element("div", {
				className: 'hitbar',
				onclick: function() {
				sidebar.classList.toggle('pinned');
			}
			}));
		}

		me.alertbox = mountElement(container, element("div", {className: 'alertbox', hidden: true}));

		if((dynmapversion != me.options.coreversion) && (dynmapversion.indexOf("-Dev") < 0)) { // Disable on dev builds
			me.alertbox.textContent = 'Web files are not matched with plugin version: All files need to be same version (' + me.options.dynmapversion + ') - try refreshing browser cache (shift-reload)';
			me.alertbox.hidden = false;
			return;
		}

		me.selectMap(me.defaultworld.defaultmap);

		this.loadComponents();
	}

	async loadComponents() {
		const pending = new Set();
		const groups = new Map();
		if (!this.nogui) {
			for (const configuration of this.options.components ?? []) {
				const type = configuration.type;
				if (!groups.has(type)) groups.set(type, []);
				groups.get(type).push(configuration);
			}
		}

		const failures = new Set();
		const available = new Map();
		const imports = [...groups.keys()].map(async type => {
			pending.add(type);
			try {
				if (!/^[a-zA-Z0-9_-]+$/.test(type)) throw new Error('Invalid component type');
				const url = builtinComponents.has(type)
					? new URL('./' + type + '.js', import.meta.url)
					: new URL('js/' + type + '.js', document.baseURI);
				const {default: Component} = await import(url);
				available.set(type, Component);
			} catch (error) {
				failures.add(type);
				console.error('Could not load AirMap component', type, error);
			} finally {
				pending.delete(type);
			}
		});

		let timer;
		await Promise.race([
			Promise.all(imports),
			new Promise(resolve => {
				timer = setTimeout(() => resolve([]), 15000);
			})
		]);
		clearTimeout(timer);
		for (const type of groups.keys()) {
			const Component = available.get(type);
			if (!Component) continue;
			try {
				for (const configuration of groups.get(type)) {
					this.components.push(new Component(this, configuration));
				}
			} catch (error) {
				failures.add(type);
				console.error('Could not initialize AirMap component', type, error);
			}
		}

		const unavailable = [...failures, ...pending];
		if (unavailable.length) {
			this.alertbox.textContent = 'Could not load components: ' + unavailable.join(', ');
			this.alertbox.hidden = false;
		}
		setTimeout(() => this.update(), this.options.updaterate);
	}

	updateSidebarHeight() {
		var me = this;

		var minContentHeight = 24;

		var minSectionsHeight = 0;
		var sectionsHeight = 0;
		var sectionsHeightWithScrollButtons = 0;
		var resizeableContentHeight = 0;
		// indexes of sections that do not benefit from resizing
		// because the content size is smaller when shown fully than when shown with scrolling arrows
		var nonResizeableSections = [];

		// collect size information about all the sections
		me.sidebarSections.forEach((section, i) => {
			var legend = outerHeight(section.legend);
			var content = section.content.scrollHeight;
			var up = outerHeight(section.upBtn);
			var down = outerHeight(section.downBtn);
			var sectionPadding = outerHeight(section.section) - contentHeight(section.section);

			var sHeight = legend + content + sectionPadding;

			sectionsHeight += sHeight;
			minSectionsHeight += legend + sectionPadding;
			sectionsHeightWithScrollButtons += sHeight;

			if (content < up + down + minContentHeight) {
				nonResizeableSections.push(i);
				minSectionsHeight += content;
			}
			else {
				resizeableContentHeight += content;
				sectionsHeightWithScrollButtons += up + down;
				minSectionsHeight += up + down + minContentHeight;
			}
		});
		var sidebarHeight = contentHeight(me.sidebar);

		// if sidebar is too small, start reducing content size
		if (sectionsHeight > sidebarHeight && sidebarHeight > minSectionsHeight) {
			var missingHeight = sectionsHeightWithScrollButtons - sidebarHeight;

			me.sidebarSections.forEach((section, i) => {
				if (nonResizeableSections.indexOf(i) > -1) {
					section.upBtn.hidden = true;
					section.downBtn.hidden = true;
					setHeight(section.content, 'auto');
					return;
				}

				section.upBtn.hidden = false;
				section.downBtn.hidden = false;

				var contentHeight = section.content.scrollHeight;
				// longer sections get resized more aggressively than shorted ones
				var proportionalMissingHeight =
					missingHeight
					* (contentHeight / resizeableContentHeight);
				setHeight(section.content, contentHeight - proportionalMissingHeight);
			});
		}
		else {
			me.sidebarSections.forEach((section, i) => {
				section.upBtn.hidden = true;
				section.downBtn.hidden = true;
				setHeight(section.content, 'auto');
			});
		}

		if (sidebarHeight < minSectionsHeight) {
			// screen size makes sidebar smaller than least usable height
			// fallback to scrollable sidebar
			Object.assign(me.sidebar.style, {overflowY: 'scroll', overflowX: 'hidden'});
		}
		else {
			Object.assign(me.sidebar.style, {overflowY: '', overflowX: ''});
		}
	}

	getProjection() { return this.maptype.getProjection(); }

	selectMapAndPan(map, location, completed) {
		if (!map) { throw "Cannot select map " + map; }
		var me = this;

		if (me.maptype === map) {
			return;
		}
		me.emit('mapchanging');
		var mapWorld = map.options.world;
		var compass = document.querySelector('.compass');
		if (compass && me.maptype) {
			compass.classList.remove('compass_' + me.maptype.options.compassview, 'compass_' + me.maptype.options.name);
		}
		compass?.classList.add('compass_' + map.options.compassview, 'compass_' + map.options.name);
		var worldChanged = me.world !== map.options.world;
		var projectionChanged = (me.maptype && me.maptype.getProjection()) !== (map && map.projection);

		var prevzoom = me.map.getZoom();

		var prevworld = me.world;

		if(worldChanged) {	// World changed - purge URL cache (tile updates unreported for other worlds)
			me.registeredTiles = [];
		    me.inittime = new Date().getTime();
		}

		if(worldChanged && me.world) {
			me.world.lastcenter = me.maptype.getProjection().fromLatLngToLocation(me.map.getCenter(), 64);
		}

		if (me.maptype) {
			me.map.removeLayer(me.maptype);
		}

		var prevmap = me.maptype;

		me.world = mapWorld;
		me.maptype = map;

		if(me.maptype.options.maxZoom < prevzoom)
			prevzoom = me.maptype.options.maxZoom;
		me.map.options.maxZoom = me.maptype.options.maxZoom;
		me.map.options.minZoom = me.maptype.options.minZoom;

		if (projectionChanged || worldChanged || location) {
			var centerPoint;
			if(location) {
				centerPoint = me.getProjection().fromLocationToLatLng(location);
			}
			else if(worldChanged) {
				var centerLocation;
				if(mapWorld.lastcenter)
					centerLocation = mapWorld.lastcenter;
				else
					centerLocation = Object.assign({ x: 0, y: 64, z: 0 }, mapWorld.center);
				centerPoint = me.getProjection().fromLocationToLatLng(centerLocation);
			}
			else {
				var prevloc = null;
				if(prevmap != null)
					prevloc = prevmap.getProjection().fromLatLngToLocation(me.map.getCenter(), 64);
				if(prevloc != null)
					centerPoint = me.getProjection().fromLocationToLatLng(prevloc);
				else
					centerPoint = me.map.getCenter();
			}
			me.map.setView(centerPoint, prevzoom, {reset: true});
		}
		else {
			me.map.setZoom(prevzoom);
		}
		me.map.addLayer(me.maptype);

		if (worldChanged) {
			me.emit('worldchanged');
		}
		me.emit('mapchanged');

		me.worldlist.querySelectorAll('.map').forEach(node => node.classList.remove('selected'));
		map.element.classList.add('selected');
		me.updateBackground();


		if (completed) {
			completed();
		}
	}

	selectMap(map, completed) {
		this.selectMapAndPan(map, null, completed);
	}

	selectWorldAndPan(world, location, completed) {
		var me = this;
		if (typeof(world) === 'string') { world = me.worlds[world]; }
		if (me.world === world) {
			if(location) {
				var latlng = me.maptype.getProjection().fromLocationToLatLng(location);
				me.panToLatLng(latlng, completed);
			}
			else {
				if (completed) { completed(); }
			}
			return;
		}
		me.selectMapAndPan(world.defaultmap, location, completed);
	}

	selectWorld(world, completed) {
		this.selectWorldAndPan(world, null, completed);
	}

	panToLocation(location, completed) {
		var me = this;

		if (location.world) {
			me.selectWorldAndPan(location.world, location, function() {
				if(completed) completed();
			});
		}
	}

	panToLayerPoint(point, completed) {
		var me = this;
		var latlng = me.map.layerPointToLatLng(point);
		me.map.panTo(latlng);
		if (completed) {
			completed();
		}
	}

	panToLatLng(latlng, completed) {
		this.map.panTo(latlng);
		if (completed) {
			completed();
		}
	}

	update() {
		var me = this;

		if (document.visibilityState === "hidden") {
		    setTimeout(function() { me.update(); }, me.options.updaterate);
			return;
		}

		const world = me.world;
		me.emit('worldupdating');
		requestJson(me.formatUrl('update', {world: world.storageid, timestamp: me.lasttimestamp, reqid: me.reqid}), function(update) {
				me.reqid++; // Bump request ID always
				if (me.world !== world || !update) {
					setTimeout(function() { me.update(); }, me.options.updaterate);
					return;
				}
				me.alertbox.hidden = true;

				if(update.error) {
					alert(update.error);
					return;
				}
				if (me.lasttimestamp == update.timestamp) { // Same as last update?
					setTimeout(function() { me.update(); }, me.options.updaterate);
					return;
				}

				if (!me.options.jsonfile) {
					me.lasttimestamp = update.timestamp;
				}
				if(me.options.confighash != update.confighash) {
				    window.location = me.getLink();
					return;
				}
				me.playerfield.textContent = me.options['msg-players'] + " [" + update.currentcount + "/" + me.options.maxcount + "]";

				me.servertime = update.servertime;
				var newserverday = (me.servertime > 23100 || me.servertime < 12900);
				if(me.serverday != newserverday) {
					me.serverday = newserverday;

					me.updateBackground();
					if(me.maptype.options.nightandday) {
						// Readd map.
						me.map.removeLayer(me.maptype);
						me.map.addLayer(me.maptype);
					}
				}

				var newplayers = {};
				(update.players ?? []).forEach((playerUpdate, index) => {
					var acct = playerUpdate.account;
					var player = me.players[acct];
					if (player) {
						me.updatePlayer(player, playerUpdate);
					} else {
						me.addPlayer(playerUpdate);
						if(me.initfollow && (me.initfollow == acct)) {
							me.followPlayer(me.players[acct]);
							me.initfollow = null;
						}
					}
					newplayers[acct] = player;
				});
				var acct;
				for(acct in me.players) {
					var player = me.players[acct];
					if(!(acct in newplayers)) {
						me.removePlayer(player);
					}
				}

				(update.updates ?? []).forEach((update, index) => {
					// Only handle updates that are actually new.
					if(!me.options.jsonfile || me.lasttimestamp <= update.timestamp) {
						me.emit('worldupdate', update);

						swtch(update.type, {
							tile: function() {
								me.maptype.updateNamedTile(update.name, update.timestamp);
							},
							playerjoin: function() {
								me.emit('playerjoin', update.playerName);
							},
							playerquit: function() {
								me.emit('playerquit', update.playerName);
							},
							component: function() {
								me.emit('component.' + update.ctype, update);
							}
						});
					}

				});

				me.emit('worldupdated', update);

				me.lasttimestamp = update.timestamp;
				me.missedupdates = 0;
				setTimeout(function() { me.update(); }, me.options.updaterate);
			}, function(status, statusText, request) {
				me.lasttimestamp--;	// Avoid same TS URL
				me.missedupdates++;
				if(me.missedupdates > 2) {
					me.alertbox.textContent = 'Could not update map: ' + (statusText || 'Could not connect to server');
					me.alertbox.hidden = false;
					me.emit('worldupdatefailed');
				}
				setTimeout(function() { me.update(); }, me.options.updaterate);
			});
	}

	getTileUrl(tileName) {
		var me = this;
		var tile = me.registeredTiles[tileName];

		if(tile == null) {
			var url = me.options.url.tiles;
			tile = this.registeredTiles[tileName] = url + escape(me.world.tileid + '/' + tileName);
		}
		return tile;
	}

	addPlayer(update) {
		var me = this;
		var player = me.players[update.account] = {
				name: update.name,
				location: new Location(me.worlds[update.world], parseFloat(update.x), parseFloat(update.y), parseFloat(update.z)),
				health: update.health,
				armor: update.armor,
				account: update.account,
				sort: update.sort
		};

		me.emit('playeradded', player);

		// Create the player-menu-item.
		var playerIconContainer;
		var menuitem = player.menuitem = element("li", {
			className: 'player',
			onclick: function(e) {
				if (me.followingPlayer !== player) {
					me.followPlayer(null);
				}
				me.panToLocation(player.location);
			}
		},
			playerIconContainer = element("span", {
				className: 'playerIcon',
				title: 'Follow player',
				onclick: function() {
					var follow = player !== me.followingPlayer;
					me.followPlayer(follow ? player : null);
				}
			},
				element("img", {src: 'images/player_face.png'})
			),
			player.menuname = element("a", {href: '#', title: 'Center on player'},
				htmlFragment(player.name)
			)
		);
		player.menuname.dataset.sort = player.sort;
		// Inject into playerlist alphabetically
		var firstNodeAfter = [...me.playerlist.children].find(item => {
			var itm = item.querySelector('a');
			var sort = Number(itm.dataset.sort);
		    if (sort > player.sort) return true;
		    if (sort < player.sort) return false;
			return (itm.textContent.toLowerCase() > player.menuname.textContent.toLowerCase());
		});
		if (firstNodeAfter) {
			firstNodeAfter.before(menuitem);
		} else {
			me.playerlist.append(menuitem);
		}
		if (me.options.showplayerfacesinmenu) {
			getMinecraftHead(me, player.account, 16, function(head) {
				playerIconContainer.querySelectorAll('img').forEach(node => node.remove());
				playerIconContainer.append(head);
			});
		}
	}

	updatePlayer(player, update) {
		var me = this;
		var location = player.location = new Location(me.worlds[update.world], parseFloat(update.x), parseFloat(update.y), parseFloat(update.z));
		player.health = update.health;
		player.armor = update.armor;
		player.name = update.name;

		me.emit('playerupdated', player);

		if (player.menuname && (player.menuname.innerHTML != player.name)) {
		    player.menuname.innerHTML = player.name;
		}

		// Update menuitem.
		if(me.options.grayplayerswhenhidden)
			player.menuitem.classList.toggle('otherworld', me.world !== location.world);

		if (player === me.followingPlayer) {
			// Follow the updated player.
			me.panToLocation(player.location);
		}
	}

	removePlayer(player) {
		var me = this;

		delete me.players[player.account];

		me.emit('playerremoved', player);

		// Remove menu item.
		player.menuitem.remove();
	}

	followPlayer(player) {
		var me = this;
		me.playerlist.querySelectorAll('.following').forEach(node => node.classList.remove('following'));

		if(player) {
			if(!player.location.world)
				return;
			player.menuitem.classList.add('following');
			me.panToLocation(player.location, function() {
				if(me.options.followmap && me.world) {
					var pmap = me.world.maps[me.options.followmap];
					if(pmap)
						me.selectMapAndPan(pmap);
				}
				if(me.options.followzoom)
					me.map.setZoom(me.options.followzoom);
			});
		}
		me.followingPlayer = player;
	}

	updateBackground() {
		var me = this;
		var col = "#000000";
		if(me.serverday) {
			if(me.maptype.options.backgroundday)
				col = me.maptype.options.backgroundday;
			else if(me.maptype.options.background)
				col = me.maptype.options.background;
		}
		else {
			if(me.maptype.options.backgroundnight)
				col = me.maptype.options.backgroundnight;
			else if(me.maptype.options.background)
				col = me.maptype.options.background;
		}
		document.querySelectorAll('.map').forEach(node => node.style.setProperty('background', col));
		document.querySelectorAll('.leaflet-tile').forEach(node => node.style.setProperty('background', col));
	}

	getParameterByName(name) {
		name = name.replace(/[\[]/,"\\\[").replace(/[\]]/,"\\\]");
		var regexS = "[\\?&]"+name+"=([^&#]*)";
		var regex = new RegExp( regexS );
		var results = regex.exec( window.location.href );
		if( results == null )
			return "";
		else
			return decodeURIComponent(results[1].replace(/\+/g, " "));
	}

	getIntParameterByName(name) {
		var v = this.getParameterByName(name);
		if(v != "") {
			v = parseInt(v, 10);
			if(v != NaN) {
				return v;
				}
		}
		return null;
	}

	getBoolParameterByName(name) {
		var v = this.getParameterByName(name);
		if(v != "") {
			if(v == "true")
				return true;
			else if(v == "false")
				return false;
		}
		return null;
	}

	addToLayerSelector(layer, name, priority) {
		var me = this;

		if(me.options.showlayercontrol != "false" && (!me.layercontrol)) {
			me.layercontrol = new DynmapLayerControl(me.options.showlayercontrol !== "pinned");
			me.map.addControl(me.layercontrol);
		}

		var i;
		for(i = 0; i < me.layersetlist.length; i++) {
			if(me.layersetlist[i].layer === layer) {
				me.layersetlist[i].priority = priority;
				me.layersetlist[i].name = name;
				break;
			}
		}
		if(i >= me.layersetlist.length) {
			me.layersetlist[i] = { layer: layer, priority: priority, name: name };
		}
		me.layersetlist.sort(function(a, b) {
			if(a.priority != b.priority)
				return a.priority - b.priority;
			else
				return ((a.name < b.name) ? -1 : ((a.name > b.name) ? 1 : 0));
		});
		if(me.options.showlayercontrol != "false") {
			for(i = 0; i < me.layersetlist.length; i++) {
				me.layercontrol.removeLayer(me.layersetlist[i].layer);
			}
			for(i = 0; i < me.layersetlist.length; i++) {
				me.layercontrol.addOverlay(me.layersetlist[i].layer, me.layersetlist[i].name, i);
			}
		}
	}

	removeFromLayerSelector(layer) {
		var me = this;
		var i;
		for(i = 0; i < me.layersetlist.length; i++) {
			if(me.layersetlist[i].layer === layer) {
				me.layersetlist.splice(i, 1);
				if(me.options.showlayercontrol != "false")
					me.layercontrol.removeLayer(layer);
				break;
			}
		}
	}

	getLink() {
		var me = this;
		var url = window.location.pathname;
		var center = me.maptype.getProjection().fromLatLngToLocation(me.map.getCenter(), 64);
		if(me.options['round-coordinates'])
			url = url + "?worldname=" + me.world.name + "&mapname=" + me.maptype.options.name + "&zoom=" + me.map.getZoom() + "&x=" + center.x + "&y=" +
				center.y + "&z=" + center.z;
		else
			url = url + "?worldname=" + me.world.name + "&mapname=" + me.maptype.options.name + "&zoom=" + me.map.getZoom() + "&x=" +
				Math.round(center.x) + "&y=" + Math.round(center.y) + "&z=" + Math.round(center.z);
		return url;
	}

	saveURL() {
		if(window.location.href.indexOf('?') > 0) {
			document.cookie="dynmapurl=" + escape(window.location);
		}
	}

	checkForSavedURL() {
		var i,x,y,ourcookies=document.cookie.split(";");
		for (i=0;i<ourcookies.length;i++) {
  			x=ourcookies[i].substr(0,ourcookies[i].indexOf("="));
  			y=ourcookies[i].substr(ourcookies[i].indexOf("=")+1);
			x=x.replace(/^\s+|\s+$/g,"");
  			if (x == "dynmapurl") {
  				var v = unescape(y);
  				document.cookie='dynmapurl=; expires=Thu, 01-Jan-70 00:00:01 GMT;';
  				if((v.indexOf('?') >= 0) && (v != window.location)) {
					window.location = v;
					return true;
				}
			}
		}
		return false;
    }
}
