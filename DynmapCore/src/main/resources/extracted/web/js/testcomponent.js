export default class TestComponent {
	constructor(dynmap) {
		console.log('initialize');
		for (const type of [
			'worldchanged', 'mapchanging', 'mapchanged', 'zoomchanged', 'worldupdating',
			'worldupdate', 'worldupdated', 'worldupdatefailed', 'playeradded', 'playerremoved', 'playerupdated'
		]) {
			dynmap.on(type, () => console.log(type));
		}
	}
}
