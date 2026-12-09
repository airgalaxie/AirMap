import {getMinecraftTime} from './minecraft.js';
import {element, mountElement} from './dom.js';
export default class Digitalclock {
	constructor(dynmap, configuration) {
		var clockContainer = mountElement(dynmap.options.container, element("div", {className: 'digitalclock largeclock'}));

		var timeout = null;

		var formatTime = function(time) {
			var formatDigits = function(n, digits) {
				var s = n.toString();
				while (s.length < digits) {
					s = '0' + s;
				}
				return s;
			}
			return formatDigits(time.hours, 2) + ':' + formatDigits(time.minutes, 2);
		};

		var setTime = function(servertime) {
			if (timeout != null) {
				window.clearTimeout(timeout);
				timeout = null;
			}
			var time = null;
			if(servertime >= 0) {
				time = getMinecraftTime(servertime);
				clockContainer.classList.add(time.day ? 'day' : 'night');
				clockContainer.classList.remove(time.night ? 'day' : 'night');
				clockContainer.textContent = formatTime(time);
			}
			else {
				clockContainer.classList.remove("day", "night");
				clockContainer.textContent = '';
			}
			if ((timeout == null) && (time != null)) {
				timeout = window.setTimeout(function() {
					timeout = null;
					setTime(time.servertime+(1000/60));
				}, 700);
			}
		};

		dynmap.on("worldupdated", (update) => {
			setTime(update.servertime);
		});
	}
}
