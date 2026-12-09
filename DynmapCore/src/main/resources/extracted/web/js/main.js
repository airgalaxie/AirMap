import {DynMap} from './map.js';

const container = document.getElementById('mcmap');
const configUrl = new URL('../../standalone/config.js', import.meta.url);
configUrl.searchParams.set('_', document.querySelector('meta[name="airmap-managed"]').content);
try {
	const {default: config} = await import(configUrl);
	const dynmap = new DynMap({...config, container});
	globalThis.dynmap = dynmap;
	document.dispatchEvent(new CustomEvent('airmap:created', {detail: dynmap}));
} catch (error) {
	console.error('Could not start AirMap', error);
	container.textContent = 'AirMap configuration could not be loaded.';
}
