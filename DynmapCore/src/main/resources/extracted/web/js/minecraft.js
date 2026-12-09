import {concatURL} from "./dynmaputils.js";

function createMinecraftHead(dynmap, player,size,completed,failed) {
	var faceImage = new Image();
	faceImage.onload = function() {
		completed(faceImage);
	};
	faceImage.onerror = function() {
		failed();
	};
	var faceimg;
	if(size == 'body')
		faceimg = 'faces/body/' + encodeURIComponent(player) + '.png';
	else
		faceimg = 'faces/' + size + 'x' + size + '/' + encodeURIComponent(player) + '.png';

	faceImage.src = concatURL(dynmap.options.url.markers, faceimg);
}

export function getMinecraftHead(dynmap, player,size,completed) {
	createMinecraftHead(dynmap, player, size, completed, function() {
		console.error('Failed to retrieve face of "', player, '" with size "', size, '"!')
	});
}

export function getMinecraftTime(servertime) {
	servertime = parseInt(servertime);
	var day = servertime >= 0 && servertime < 13700;
	return {
		servertime: servertime,
		days: parseInt((servertime+8000) / 24000),

		// Assuming it is day at 6:00
		hours: (parseInt(servertime / 1000)+6) % 24,
		minutes: parseInt(((servertime / 1000) % 1) * 60),
		seconds: parseInt(((((servertime / 1000) % 1) * 60) % 1) * 60),

		day: day,
		night: !day
	};
}

export function chat_encoder(dynmap, message) {
    if (dynmap.options.cyrillic) {
    	if(message.source === 'player') {
        	var utftext = "";
        	for (var n = 0; n < message.text.length; n++) {
	        	var c = message.text.charCodeAt(n);
            	if (c >= 192) {
            	var c = message.text.charCodeAt(n);
                	utftext += String.fromCharCode(c+848);
            	}
            	else if (c == 184) { utftext += String.fromCharCode(1105); }
            	else {
                	utftext += String.fromCharCode(c);
            	}
        	}
        	return utftext
	    }
    }
    return message.text;
}
