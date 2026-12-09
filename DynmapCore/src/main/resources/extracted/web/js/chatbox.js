import {chat_encoder, getMinecraftHead} from './minecraft.js';
import {element, htmlFragment} from './dom.js';

export default class Chatbox {
	constructor(dynmap, configuration) {
		if (dynmap.getBoolParameterByName('hidechat')) return;

		const messages = element('div', {
			className: 'messagelist',
			style: {maxHeight: (configuration.visiblelines || 6) + 'em'}
		});
		dynmap.options.container.append(element('div', {className: 'chat'}, messages));

		if (configuration.scrollback) {
			messages.classList.add('scrollback');
			messages.addEventListener('click', () => { messages.hidden = true; });
		}

		const addRow = row => {
			if (configuration.scrollback) {
				const children = [...messages.children];
				const excess = Math.max(0, children.length - configuration.scrollback);
				children.slice(0, excess).forEach(child => child.remove());
			} else {
				setTimeout(() => row.remove(), configuration.messagettl * 1000);
			}
			messages.append(row);
			messages.hidden = false;
			messages.scrollTop = messages.scrollHeight;
		};
		const addPlayerNotice = (playerName, namedMessage, hiddenMessage) => {
			const message = playerName ? namedMessage.replace('%playername%', playerName) : hiddenMessage;
			if (message) addRow(element('div', {className: 'messagerow'}, htmlFragment(message)));
		};

		dynmap.on('playerjoin', playerName =>
			addPlayerNotice(playerName, dynmap.options.joinmessage, dynmap.options['msg-hiddennamejoin']));
		dynmap.on('playerquit', playerName =>
			addPlayerNotice(playerName, dynmap.options.quitmessage, dynmap.options['msg-hiddennamequit']));

		dynmap.on('chat', message => {
			const row = element('div', {className: 'messagerow'});
			const icon = element('span', {className: 'messageicon'});
			if (message.source === 'player' && message.account) {
				if (configuration.showplayerfaces) {
					getMinecraftHead(dynmap, message.account, 16, head => {
						head.classList.add('playerMessageIcon');
						icon.append(head);
					});
				}
				const world = dynmap.players[message.account]?.location.world;
				if (configuration.showworld && world) {
					row.append(element('span', {className: 'messagetext', textContent: '[' + world.name + ']'}));
				}
			}
			row.append(icon);
			if (message.channel) {
				row.append(element('span', {className: 'messagetext', textContent: '[' + message.channel + '] '}));
			}
			if (message.name) {
				row.append(element('span', {className: 'messagetext'}, htmlFragment(' ' + message.name + ': ')));
			}
			row.append(element('span', {className: 'messagetext', textContent: chat_encoder(dynmap, message)}));
			addRow(row);
		});
	}
}
