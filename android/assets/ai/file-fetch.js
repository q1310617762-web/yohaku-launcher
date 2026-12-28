/* Android WebView 的 fetch 不支持 file://。必须在本 bundle 之前安装，
 * 因为 easy-live2d 会在模块初始化时捕获 window.fetch。 */
(function () {
  var nativeFetch = window.fetch;
  if (!nativeFetch) return;
  window.fetch = function (input, init) {
    var url = typeof input === 'string' ? input
      : (input && (input.url || input.href)) ? (input.url || input.href)
      : String(input || '');
    if (!/^file:/i.test(url)) return nativeFetch.call(this, input, init);
    return new Promise(function (resolve, reject) {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', url, true);
      xhr.responseType = 'arraybuffer';
      xhr.onload = function () {
        if (xhr.status === 0 || (xhr.status >= 200 && xhr.status < 300)) {
          var clean = url.split('?')[0].toLowerCase();
          var type = clean.endsWith('.json') ? 'application/json'
            : clean.endsWith('.png') ? 'image/png'
            : clean.endsWith('.jpg') || clean.endsWith('.jpeg') ? 'image/jpeg'
            : 'application/octet-stream';
          try {
            var headers = new Headers();
            headers.set('Content-Type', type);
            resolve(new Response(xhr.response, { status: 200, statusText: 'OK', headers: headers }));
          } catch (e) { reject(e); }
        } else {
          reject(new Error('file fetch HTTP ' + xhr.status));
        }
      };
      xhr.onerror = function () { reject(new Error('file fetch failed: ' + url)); };
      xhr.send();
    });
  };
})();
