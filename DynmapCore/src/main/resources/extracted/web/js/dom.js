export function element(tag, properties, ...children) {
	const node = document.createElement(tag);
	if (properties) {
		const {style, ...attributes} = properties;
		Object.assign(node, attributes);
		if (style) {
			for (const [name, value] of Object.entries(style)) {
				if (name.includes('-')) node.style.setProperty(name, value);
				else node.style[name] = value;
			}
		}
	}
	node.append(...children);
	return node;
}

export function mountElement(parent, node) {
	parent.append(node);
	return node;
}

// Marker descriptions and formatted player names already arrive as HTML.
export function htmlFragment(markup) {
	const template = document.createElement('template');
	template.innerHTML = markup ?? '';
	return template.content;
}

export function outerHeight(node) {
	const wasHidden = node.hidden;
	node.hidden = false;
	const styles = getComputedStyle(node);
	const height = node.getBoundingClientRect().height + cssNumber(styles.marginTop) + cssNumber(styles.marginBottom);
	node.hidden = wasHidden;
	return height;
}

export function contentHeight(node) {
	const styles = getComputedStyle(node);
	return Math.max(0, node.clientHeight - cssNumber(styles.paddingTop) - cssNumber(styles.paddingBottom));
}

function cssNumber(value) {
	return parseFloat(value) || 0;
}

export function setHeight(node, height) {
	node.style.height = typeof height === 'number' ? Math.max(0, height) + 'px' : height;
}
