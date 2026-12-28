// KitePlayer 0.4.0 reads a subtitle file only from an http address. KiteWebImpl puts this prefix
// before the blob address of a picked file, and it is removed here when the file is read.
const PREFIX = 'https://synkplay.invalid/';
const open = XMLHttpRequest.prototype.open;
XMLHttpRequest.prototype.open = function (method, url, ...rest) {
    const address = String(url);
    return open.call(this, method, address.startsWith(PREFIX) ? address.slice(PREFIX.length) : url, ...rest);
};
