(function () {
  function svg(pathD, size) {
    var s = size || 18;
    return '<svg class="ico" width="' + s + '" height="' + s + '" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">' + pathD + '</svg>';
  }

  window.ShuaIcons = {
    arrowBack: function (s) {
      return svg('<path d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"/>', s || 18);
    },
    fileOpen: function (s) {
      return svg('<path d="M14 2H6c-1.1 0-2 .9-2 2v16c0 1.1.89 2 1.99 2H15v-8h5V8l-6-6zm-1 7V3.5L18.5 9H13zm4 12.66V16h5.66v2h-2.24l2.95 2.95-1.41 1.41L19 19.41v2.24h-2z"/>', s || 18);
    },
    autoAwesome: function (s) {
      return svg('<path d="M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25-2.75L23 19l-2.75-1.25L19 15z"/>', s || 16);
    },
    add: function (s) {
      return svg('<path d="M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"/>', s || 18);
    },
    delete: function (s) {
      return svg('<path d="M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"/>', s || 16);
    },
    search: function (s) {
      return svg('<path d="M15.5 14h-.79l-.28-.27A6.471 6.471 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z"/>', s || 18);
    },
    moreVert: function (s) {
      return svg('<path d="M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z"/>', s || 18);
    },
    close: function (s) {
      return svg('<path d="M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z"/>', s || 18);
    },
    expandMore: function (s) {
      return svg('<path d="M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z"/>', s || 18);
    },
    expandLess: function (s) {
      return svg('<path d="M12 8l-6 6 1.41 1.41L12 10.83l4.59 4.58L18 14z"/>', s || 18);
    },
    unfoldMore: function (s) {
      return svg('<path d="M12 5.83L15.17 9l1.41-1.41L12 3 7.41 7.59 8.83 9 12 5.83zm0 12.34L8.83 15l-1.41 1.41L12 21l4.59-4.59L15.17 15 12 18.17z"/>', s || 16);
    },
    unfoldLess: function (s) {
      return svg('<path d="M7.41 18.59L8.83 20 12 16.83 15.17 20l1.41-1.41L12 14l-4.59 4.59zm9.18-13.18L15.17 4 12 7.17 8.83 4 7.41 5.41 12 10l4.59-4.59z"/>', s || 16);
    },
    centerFocus: function (s) {
      return svg('<path d="M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm-7 7H3v4c0 1.1.9 2 2 2h4v-2H5v-4zM5 5h4V3H5c-1.1 0-2 .9-2 2v4h2V5zm14-2h-4v2h4v4h2V5c0-1.1-.9-2-2-2zm0 16h-4v2h4c1.1 0 2-.9 2-2v-4h-2v4z"/>', s || 18);
    },
    tune: function (s) {
      return svg('<path d="M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z"/>', s || 18);
    },
    play: function (s) {
      return svg('<path d="M8 5v14l11-7z"/>', s || 16);
    },
    check: function (s) {
      return svg('<path d="M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"/>', s || 16);
    },
    checkBox: function (s) {
      return svg('<path d="M19 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.11 0 2-.9 2-2V5c0-1.1-.89-2-2-2zm-9 14l-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-9 9z"/>', s || 18);
    },
    checkBoxBlank: function (s) {
      return svg('<path d="M19 5v14H5V5h14m0-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z"/>', s || 18);
    },
    description: function (s) {
      return svg('<path d="M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6zm2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z"/>', s || 18);
    },
    hub: function (s) {
      return svg('<path d="M12 2a3 3 0 0 1 3 3c0 1.3-.84 2.4-2 2.82v2.36a4.96 4.96 0 0 1 2.75 1.71l2.11-1.22a3 3 0 1 1 1 1.73l-2.1 1.21c.15.44.24.9.24 1.39 0 .49-.09.95-.24 1.39l2.1 1.21a3 3 0 1 1-1 1.73l-2.11-1.22A4.98 4.98 0 0 1 12 20a4.98 4.98 0 0 1-3.75-1.89l-2.11 1.22a3 3 0 1 1-1-1.73l2.1-1.21A4.9 4.9 0 0 1 7 15c0-.49.09-.95.24-1.39l-2.1-1.21a3 3 0 1 1 1-1.73l2.11 1.22A4.96 4.96 0 0 1 11 10.18V7.82A2.99 2.99 0 0 1 12 2z"/>', s || 20);
    },
    exportBox: function (s) {
      return svg('<path d="M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z"/>', s || 17);
    },
    edit: function (s) {
      return svg('<path d="M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04a.996.996 0 0 0 0-1.41l-2.34-2.34a.996.996 0 0 0-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z"/>', s || 16);
    }
  };
})();
