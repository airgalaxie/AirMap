export function requestJson(url, onSuccess, onError = () => {}) {
	const headers = {Accept: 'application/json'};
	if (new URL(url, document.baseURI).origin === location.origin) {
		headers['X-Requested-With'] = 'XMLHttpRequest';
	}
	fetch(url, {headers})
		.then(async response => {
			if (response.status !== 200) {
				const error = new Error(response.statusText);
				error.status = response.status;
				throw error;
			}
			const body = await response.text();
			return body ? JSON.parse(body) : null;
		})
		.then(onSuccess, error => onError(error.status ?? 0, error.message));
}
