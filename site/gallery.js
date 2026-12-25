const screenshots = document.querySelectorAll('.phone img');
const names = ['Player', 'Library', 'Home'];
const caption = document.querySelector('figcaption span');
let current = 0;

function changeScreen(step) {
    screenshots[current].hidden = true;
    current = (current + step + screenshots.length) % screenshots.length;
    screenshots[current].hidden = false;
    caption.textContent = names[current];
}

const [previous, next] = document.querySelectorAll('figcaption button');
previous.onclick = () => changeScreen(-1);
next.onclick = () => changeScreen(1);
