import {swtch} from "./dynmaputils.js";

export default class Chat {
	constructor(dynmap, configuration) {

		if(dynmap.getBoolParameterByName("hidechat"))
			return;

		// Provides 'chat'-events by monitoring the world-updates.
		dynmap.on("worldupdate", (update) => {
			swtch(update.type, {
				chat: function() {
					dynmap.emit('chat', {source: update.source, name: update.playerName, text: update.message, account: update.account,
	                channel: update.channel});
				}
			});
		});

	}
}
