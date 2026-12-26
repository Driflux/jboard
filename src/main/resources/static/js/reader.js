(() => {
	const wide = window.matchMedia("(min-width: 64rem)");
	const status = document.getElementById("reader-status");
	let latestPreview = 0;
	let latestAction = 0;

	const fetchPage = async (url) => {
		const response = await fetch(url, { headers: { Accept: "text/html" } });
		if (!response.ok) {
			throw new Error(`HTTP ${response.status}`);
		}
		return new DOMParser().parseFromString(await response.text(), "text/html");
	};

	const announce = (message) => {
		status.textContent = "";
		window.setTimeout(() => {
			status.textContent = message;
		}, 50);
	};

	const appendDays = (fetched) => {
		const feed = document.getElementById("feed");
		const more = feed.querySelector(".more");
		let firstNew = null;
		for (const day of fetched.querySelectorAll("#feed .day")) {
			const days = feed.querySelectorAll(".day");
			const last = days[days.length - 1];
			const items = [...day.querySelectorAll(".item")];
			if (last && last.dataset.date === day.dataset.date) {
				last.querySelector(".items").append(...items);
			} else {
				more.before(day);
			}
			firstNew ??= items[0];
		}
		const nextMore = fetched.querySelector("#feed .more");
		if (nextMore) {
			more.replaceWith(nextMore);
		} else {
			more.remove();
		}
		return firstNew;
	};

	const markSelected = (links) => {
		const selected = new URLSearchParams(window.location.search).get("item");
		links
			.filter((link) => new URL(link.href).searchParams.get("item") === selected)
			.forEach((link) => link.setAttribute("aria-current", "true"));
	};

	const loadMore = async (link) => {
		if (link.getAttribute("aria-busy") === "true") {
			return;
		}
		link.setAttribute("aria-busy", "true");
		const action = ++latestAction;
		try {
			const fetched = await fetchPage(link.href);
			const count = fetched.querySelectorAll("#feed .item").length;
			const titleLinks = [...fetched.querySelectorAll("#feed .to-preview")];
			const firstNew = appendDays(fetched);
			markSelected(titleLinks);
			announce(`글 ${count}개를 더 불러왔습니다.`);
			if (action === latestAction) {
				firstNew?.querySelector(wide.matches ? ".to-preview" : ".to-original")?.focus();
			}
		} catch {
			if (action === latestAction) {
				window.location.assign(link.href);
			} else {
				link.removeAttribute("aria-busy");
			}
		}
	};

	const showPreview = async (link) => {
		const request = ++latestPreview;
		const action = ++latestAction;
		try {
			const fetched = await fetchPage(link.href);
			if (request !== latestPreview) {
				return;
			}
			const preview = document.getElementById("preview");
			preview.replaceChildren(...fetched.getElementById("preview").childNodes);
			document.querySelectorAll(".to-preview[aria-current]").forEach((current) => current.removeAttribute("aria-current"));
			link.setAttribute("aria-current", "true");
			const address = new URL(link.href);
			address.searchParams.delete("cursor");
			window.history.replaceState(null, "", address);
			if (action === latestAction) {
				preview.focus();
			}
		} catch {
			if (action === latestAction) {
				window.location.assign(link.href);
			}
		}
	};

	document.addEventListener("click", (event) => {
		if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
			return;
		}
		const more = event.target.closest(".more a");
		if (more) {
			event.preventDefault();
			loadMore(more);
			return;
		}
		const preview = event.target.closest("a.to-preview");
		if (preview && wide.matches) {
			event.preventDefault();
			showPreview(preview);
		}
	});
})();
