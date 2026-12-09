import {element} from './dom.js';

export function createSection(labelText, content) {
	const legend = element('legend', {textContent: labelText});
	const upBtn = createScrollButton(true, content);
	const downBtn = createScrollButton(false, content);
	content.classList.add('content');
	content.addEventListener('wheel', event => {
		const unit = [1, 16, content.clientHeight][event.deltaMode] ?? 1;
		content.scrollTop += event.deltaY * unit;
		event.preventDefault();
	}, {passive: false});
	const section = element('fieldset', {className: 'section'}, legend, upBtn, content, downBtn);
	return {section, legend, upBtn, content, downBtn};
}

export function createListSection(labelText) {
	return createSection(labelText, element('ul', {className: 'list'}));
}

function createScrollButton(up, target) {
	const button = element('div', {className: up ? 'scrollup' : 'scrolldown'});
	let frame;
	let started;
	let startTop;
	button.addEventListener('pointerdown', event => {
		if (event.button !== 0 || frame !== undefined) return;
		button.setPointerCapture(event.pointerId);
		started = performance.now();
		startTop = target.scrollTop;
		const scroll = now => {
			const elapsed = Math.min(now - started, 3000);
			target.scrollTop = startTop + (up ? -1 : 1) * elapsed / 10;
			frame = elapsed < 3000 ? requestAnimationFrame(scroll) : undefined;
		};
		frame = requestAnimationFrame(scroll);
	});
	button.addEventListener('lostpointercapture', () => {
		cancelAnimationFrame(frame);
		frame = undefined;
	});
	return button;
}
