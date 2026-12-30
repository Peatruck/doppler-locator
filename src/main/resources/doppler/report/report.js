// Draws the maps and charts from reportData, which the program writes into the page just before this script.

const tooltip = document.getElementById('tooltip');
const mapsBox = document.getElementById('maps');
const chartsBox = document.getElementById('charts');

/* Tooltip */

const TOOLTIP_OFFSET = 14;
const TOOLTIP_EDGE_MARGIN = 8;

function showTooltip(event, html) {
  tooltip.innerHTML = html;
  tooltip.style.display = 'block';
  const furthestLeft = innerWidth - tooltip.offsetWidth - TOOLTIP_EDGE_MARGIN;
  tooltip.style.left = `${Math.min(furthestLeft, event.clientX + TOOLTIP_OFFSET)}px`;
  tooltip.style.top = `${event.clientY + TOOLTIP_OFFSET}px`;
}

function hideTooltip() {
  tooltip.style.display = 'none';
}

/* Colours for misfit, from a good fit to a poor one */

const MISFIT_COLOURS = ['#0f4a96', '#1757ac', '#1b64be', '#2370cd', '#257de0', '#519ced', '#6aabf1', '#9dc8f7', '#cce3fd'];
const BEST_MISFIT_PERCENT = 0.3;
const MISFIT_PERCENT_RANGE = 1;

function misfitColour(misfitPercent) {
  const last = MISFIT_COLOURS.length - 1;
  const position = Math.round((misfitPercent - BEST_MISFIT_PERCENT) / MISFIT_PERCENT_RANGE * last);
  return MISFIT_COLOURS[Math.max(0, Math.min(last, position))];
}

/* Shared pieces of SVG and HTML */

function polyline(points, colour, width, attributes = '') {
  const pointList = points.map(point => point.join()).join(' ');
  return `<polyline points="${pointList}" fill="none" stroke="${colour}" stroke-width="${width}" stroke-linejoin="round" stroke-linecap="round" ${attributes}/>`;
}

function bestPlaceMarker(x, y) {
  return `<circle cx="${x}" cy="${y}" r="7" fill="var(--predicted)" stroke="#fff" stroke-width="2.5"/>`;
}

function reliefImage(map) {
  return `<image class=relief href="${map.image}" width="${map.width}" height="${map.height}"/>`;
}

function legendLine(colour, text) {
  return `<span><b style="background:${colour}"></b>${text}</span>`;
}

const MISFIT_LEGEND = '<span>Better fit <b class=ramp></b> worse</span>';
const BEST_PLACE_LEGEND = '<span><b class=best-place></b>Best place</span>';

function addCard(box, title, subtitle, body, legend) {
  const card = document.createElement('section');
  card.innerHTML = `<h2>${title}</h2><p class=sub>${subtitle}</p>${body}<div class=legend>${legend}</div>`;
  box.append(card);
  return card;
}

/** Shows a tooltip over the shapes of a map. describe gives its HTML from a shape's data attributes, if it has any. */
function addMapTooltips(card, describe) {
  const svg = card.querySelector('svg');
  svg.onmousemove = event => {
    const description = describe(event.target.dataset);
    if (description === undefined) {
      hideTooltip();
    } else {
      showTooltip(event, description);
    }
  };
  svg.onmouseleave = hideTooltip;
}

/* Maps */

function drawUkMap(map) {
  const gridLines = map.gridLines.map(points => polyline(points, 'var(--soft)', 0.6, 'opacity=".45"')).join('');
  const gridNames = map.gridNames
    .map(({x, y, name}) => `<text x="${x}" y="${y}" style="font-size:9px" opacity=".8">${name}</text>`).join('');
  const squares = map.squares.map((square, index) =>
    `<rect data-square="${index}" x="${square.x}" y="${square.y}" width="${square.width}" height="${square.height}" rx="1.5" fill="${misfitColour(square.misfit)}" stroke="var(--surface)" stroke-width=".8"/>`).join('');

  const card = addCard(mapsBox, 'Where in the UK', 'Candidate places in 20 km squares, over the 100 km National Grid',
    `<svg viewBox="0 0 ${map.width} ${map.height}" role="img" aria-label="Map of the UK with candidate places">`
      + reliefImage(map) + gridLines + gridNames + squares + bestPlaceMarker(...map.best) + '</svg>',
    MISFIT_LEGEND + BEST_PLACE_LEGEND);
  addMapTooltips(card, ({square: index}) => {
    if (index === undefined) {
      return undefined;
    }
    const square = map.squares[index];
    return `<b>${square.place}</b><br>Misfit ${square.misfit}%<br>${square.flights}`;
  });
}

function drawCloseUpMap(map) {
  const middle = map.width / 2;
  const halfCell = map.cellSize / 2;
  const cells = map.cells.map((cell, index) =>
    `<rect data-cell="${index}" x="${cell.x - halfCell}" y="${cell.y - halfCell}" width="${map.cellSize}" height="${map.cellSize}" fill="${misfitColour(cell.misfit)}" opacity=".85"/>`).join('');
  const tracks = map.tracks.map((track, index) =>
    polyline(track.points, 'var(--surface)', 4.5)
      + polyline(track.points, 'var(--track)', 2.2, `data-track="${index}"`)).join('');
  const flights = [...new Set(map.tracks.map(track => track.flight))];

  const card = addCard(mapsBox, 'Close-up of the best place', '10 km across; each square is 250 m',
    `<svg viewBox="0 0 ${map.width} ${map.height}" role="img" aria-label="Close-up map of the best place">`
      + reliefImage(map) + cells + tracks + bestPlaceMarker(middle, middle) + scaleBar(map) + '</svg>',
    MISFIT_LEGEND + BEST_PLACE_LEGEND + legendLine('var(--track)', `Flight path: ${flights.join(', ')}`));
  addMapTooltips(card, ({track, cell}) => {
    if (track !== undefined) {
      return map.tracks[track].flight;
    }
    return cell === undefined ? undefined : `Misfit ${map.cells[cell].misfit}%`;
  });
}

function scaleBar(map) {
  const length = 2 * map.unitsPerKilometre;
  return `<g transform="translate(14 ${map.height - 16})">`
    + `<rect x="-6" y="-16" width="${length + 12}" height="24" rx="4" fill="var(--surface)" opacity=".85"/>`
    + `<path d="M0 -4V0H${length}V-4" stroke="var(--ink)" fill="none"/>`
    + `<text x="${map.unitsPerKilometre}" y="-4" text-anchor="middle">2 km</text></g>`;
}

/* Charts against time */

const CHART_WIDTH = 980;
const CHART_MARGIN = {left: 52, right: 12, top: 10, bottom: 30};
const TIME_STEPS = [10, 20, 30, 60, 120, 300, 600];
const LONGEST_TIME_STEP = 1200;
const MAX_TIME_LABELS = 11;

/**
 * Draws lines against time in seconds.
 *
 * chart.height          height in SVG units
 * chart.times           [first, last]
 * chart.values          [lowest, highest]
 * chart.axisScale       function that turns a value into something to space evenly, such as Math.log
 * chart.ticks           values to label
 * chart.formatTick      function from a tick to its label
 * chart.formatValue     function from a value to its text in the tooltip
 * chart.series          [{start, values, colour, name, isDashed}], with one value per second and null for gaps
 * chart.legend          HTML shown below
 * chart.drawBackground  optional function from the scales to SVG drawn under everything else
 * chart.drawForeground  the same, for SVG drawn over the grid and under the lines
 */
function drawChart(title, subtitle, chart) {
  const {height, series, axisScale} = chart;
  const [firstTime, lastTime] = chart.times;
  const [lowest, highest] = chart.values.map(axisScale);
  const left = CHART_MARGIN.left;
  const right = CHART_WIDTH - CHART_MARGIN.right;
  const top = CHART_MARGIN.top;
  const bottom = height - CHART_MARGIN.bottom;
  const scales = {
    x: time => left + (time - firstTime) / (lastTime - firstTime) * (right - left),
    y: value => top + (1 - (axisScale(value) - lowest) / (highest - lowest)) * (bottom - top),
    top,
    bottom,
  };

  const content = (chart.drawBackground?.(scales) ?? '')
    + chart.ticks.map(tick => valueLine(scales.y(tick), left, right, chart.formatTick(tick))).join('')
    + timeLabels(firstTime, lastTime, scales.x, height - 10)
    + `<line x1="${left}" x2="${right}" y1="${bottom}" y2="${bottom}" stroke="var(--axis)"/>`
    + (chart.drawForeground?.(scales) ?? '')
    + series.map(line => seriesLines(line, scales)).join('');
  const card = addCard(chartsBox, title, subtitle,
    `<svg viewBox="0 0 ${CHART_WIDTH} ${height}" role="img" aria-label="${title}">${content}`
      + `<line class=crosshair y1="${top}" y2="${bottom}" stroke="var(--axis)" visibility="hidden"/>`
      + `<rect x="${left}" y="${top}" width="${right - left}" height="${bottom - top}" fill="transparent"/></svg>`,
    chart.legend);

  const timeAt = x => firstTime + (x - left) / (right - left) * (lastTime - firstTime);
  addCrosshair(card, chart, timeAt);
}

function valueLine(y, left, right, label) {
  return `<line x1="${left}" x2="${right}" y1="${y}" y2="${y}" stroke="var(--grid)"/>`
    + `<text x="${left - 8}" y="${y + 4}" text-anchor="end">${label}</text>`;
}

function timeLabels(firstTime, lastTime, x, y) {
  const step = TIME_STEPS.find(candidate => (lastTime - firstTime) / candidate <= MAX_TIME_LABELS) ?? LONGEST_TIME_STEP;
  let labels = '';
  for (let time = Math.ceil(firstTime / step) * step; time <= lastTime; time += step) {
    labels += `<text x="${x(time)}" y="${y}" text-anchor="middle">${time} s</text>`;
  }
  return labels;
}

/** One line for each run of values without a gap. */
function seriesLines({start, values, colour, isDashed}, {x, y}) {
  const runs = [[]];
  values.forEach((value, second) => {
    if (value === null) {
      runs.push([]);
    } else {
      runs.at(-1).push([x(start + second).toFixed(1), y(value).toFixed(1)]);
    }
  });
  return runs
    .filter(run => run.length > 1)
    .map(run => polyline(run, colour, 2, isDashed ? 'stroke-dasharray="6 5"' : ''))
    .join('');
}

/** Shows every line's value at the time under the pointer. */
function addCrosshair(card, chart, timeAt) {
  const svg = card.querySelector('svg');
  const crosshair = card.querySelector('.crosshair');
  const hide = () => {
    crosshair.setAttribute('visibility', 'hidden');
    hideTooltip();
  };
  svg.onmouseleave = hide;
  svg.onmousemove = event => {
    const bounds = svg.getBoundingClientRect();
    const x = (event.clientX - bounds.left) / bounds.width * CHART_WIDTH;
    const time = timeAt(x);
    if (time < chart.times[0] || time > chart.times[1]) {
      hide();
      return;
    }
    crosshair.setAttribute('x1', x);
    crosshair.setAttribute('x2', x);
    crosshair.setAttribute('visibility', 'visible');
    const lines = chart.series.map(({start, values, name}) => {
      const value = values[Math.round(time - start)];
      return value == null ? '' : `<br>${name}: ${chart.formatValue(value)}`;
    }).join('');
    showTooltip(event, `<b>${Math.round(time)} s</b>${lines}`);
  };
}

function drawToneChart(tones) {
  const heard = tones.heard.map(tone => ({...tone, colour: 'var(--heard)', name: 'Heard'}));
  const predicted = tones.predicted.map(tone =>
    ({...tone, colour: 'var(--predicted)', name: `Predicted, ${tone.flight}`, isDashed: true}));
  const heardLegend = heard.length ? legendLine('var(--heard)', 'Heard') : 'No aircraft tone was found.';
  const predictedLegend = predicted.length
    ? legendLine('var(--predicted)', 'Predicted at the best place from the flight data (dashed)') : '';

  drawChart('Aircraft tones', 'Propeller pitch through the recording, over the sound itself (grey)', {
    height: 300,
    times: [0, tones.duration],
    values: [tones.lowestFrequency, tones.highestFrequency],
    axisScale: Math.log,
    ticks: [50, 70, 100, 140],
    formatTick: frequency => `${frequency} Hz`,
    formatValue: frequency => `${frequency.toFixed(1)} Hz`,
    drawBackground: ({x, y}) => {
      const left = x(tones.imageStart);
      const top = y(tones.highestFrequency);
      return `<image href="${tones.image}" x="${left}" y="${top}" width="${x(tones.imageEnd) - left}" height="${y(tones.lowestFrequency) - top}" preserveAspectRatio="none"/>`;
    },
    drawForeground: ({x, top, bottom}) => tones.cuts.map(cut =>
      `<line x1="${x(cut)}" x2="${x(cut)}" y1="${top}" y2="${bottom}" stroke="var(--ink)" stroke-dasharray="2 4"/>`
        + `<text x="${x(cut) + 5}" y="${top + 12}">likely cut</text>`).join(''),
    series: [...heard, ...predicted],
    legend: heardLegend + predictedLegend,
  });
}

function drawHumChart(hum) {
  // Ticks are 0.02 Hz apart, and the axis ends on ticks a little beyond the values.
  const ticksPerHertz = 50;
  const maxTicks = 7;
  const known = [...hum.heard, ...hum.grid].filter(frequency => frequency !== null);
  const firstTick = Math.floor(Math.min(...known) * ticksPerHertz - 0.2);
  const lastTick = Math.ceil(Math.max(...known) * ticksPerHertz + 0.2);
  const ticks = [];
  for (let tick = firstTick; tick <= lastTick; tick++) {
    ticks.push(tick / ticksPerHertz);
  }

  drawChart('Mains hum against the national grid',
    `Recording began ${hum.recordingStart}. Typical difference ${hum.difference} Hz; the next best time differs by ${hum.nextDifference} Hz`, {
      height: 240,
      times: [hum.start, hum.start + hum.heard.length],
      values: [firstTick / ticksPerHertz, lastTick / ticksPerHertz],
      axisScale: frequency => frequency,
      ticks: ticks.length > maxTicks ? ticks.filter((_, index) => index % 2 === 0) : ticks,
      formatTick: frequency => frequency.toFixed(2),
      formatValue: frequency => `${frequency.toFixed(3)} Hz`,
      series: [
        {start: hum.start, values: hum.grid, colour: 'var(--predicted)', name: 'Grid'},
        {start: hum.start, values: hum.heard, colour: 'var(--heard)', name: 'Heard', isDashed: true},
      ],
      legend: legendLine('var(--predicted)', 'Grid (NESO)') + legendLine('var(--heard)', 'Heard in the recording (dashed)'),
    });
}

if (reportData.ukMap.best) {
  drawUkMap(reportData.ukMap);
} else {
  document.getElementById('places').remove();
}
if (reportData.closeUp) {
  drawCloseUpMap(reportData.closeUp);
}
drawToneChart(reportData.tones);
if (reportData.hum) {
  drawHumChart(reportData.hum);
}
