export default class Inactive {
	constructor(dynmap, configuration) {
		var inactivetimer = null;
		onactivity();
		for (const type of ['pointermove', 'pointerup', 'keydown']) {
			document.addEventListener(type, onactivity, {passive: true});
		}
		function onactivity() {
			clearTimeout(inactivetimer);
			inactivetimer = setTimeout(oninactive, (configuration.timeout || 1800)*1000);
		}
		function oninactive() {
			if (configuration.showmessage) {
				alert(configuration.showmessage);
			}
			if (configuration.redirecturl) {
				window.location = configuration.redirecturl;
			}
		}
	}
}
