import {getMinecraftTime} from './minecraft.js';
import {element, mountElement} from './dom.js';
export default class Timeofdayclock {
	constructor(dynmap, configuration) {

		var timeout = null;

		var clockContainer = mountElement(dynmap.options.container, element("div", {className: 'largeclock timeofday'}));

		var sun = mountElement(clockContainer, element("div", {
			className: 'timeofday sun',
			style: {height: '60px', backgroundPosition: '-150px -150px'}
		}));

		var moon = mountElement(sun, element("div", {
			className: 'timeofday moon',
			style: {height: '60px', backgroundPosition: '-150px -150px'}
		}));

		if (configuration.showdigitalclock) {
			var clock = mountElement(clockContainer, element("div", {className: 'timeofday digitalclock'}));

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
					clock.classList.add(time.day ? 'day' : 'night');
					clock.classList.remove(time.night ? 'day' : 'night');
					clock.textContent = formatTime(time);
				}
				else {
					clock.classList.remove("day", "night");
					clock.textContent = '';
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
		if(configuration.showweather) {
			var weather = mountElement(clockContainer, element("div", {className: 'weather'}));

			var setWeather = function(hasStorm, isThundering, time) {
				var daynight = (time > 23100 || time < 12900) ? "_day" : "_night";
				var cls = 'sunny';
				if (hasStorm) {
					cls = 'stormy';
					if (isThundering) {
						cls = 'thunder';
					}
				}
				weather.classList.remove("stormy_day", "stormy_night", "sunny_day", "sunny_night", "thunder_day", "thunder_night");
				weather.classList.add(cls + daynight);
			};

			dynmap.on("worldupdated", (update) => {
				setWeather(update.hasStorm, update.isThundering, update.servertime);
			});
		}
		dynmap.on("worldupdated", (update) => {
			var sunangle;
			var time = update.servertime;

			if(time > 23100 || time < 12900) {
				//day mode
				var movedtime = time + 900;
				movedtime = (movedtime >= 24000) ? movedtime - 24000 : movedtime;
				//Now we have 0 -> 13800 for the day period
				//Divide by 13800*2=27600 instead of 24000 to compress day
			    sunangle = ((movedtime)/27600 * 2 * Math.PI);
			} else {
				//night mode
				var movedtime = time - 12900;
				//Now we have 0 -> 10200 for the night period
				//Divide by 10200*2=20400 instead of 24000 to expand night
			    sunangle = Math.PI + ((movedtime)/20400 * 2 * Math.PI);
			}

			var moonangle = sunangle + Math.PI;

			if(time >= 0) {
				sun.style.setProperty('background-position', (-50 * Math.cos(sunangle)) + 'px ' + (-50 * Math.sin(sunangle)) + 'px');
				moon.style.setProperty('background-position', (-50 * Math.cos(moonangle)) + 'px ' + (-50 * Math.sin(moonangle)) + 'px');
			}
			else {
				sun.style.setProperty('background-position', '-150px -150px');
				moon.style.setProperty('background-position', '-150px -150px');
			}
		});
	}
}
