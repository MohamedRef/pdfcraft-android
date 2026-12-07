//! The second page finder (#1055): its map reading on maps made by hand, and the network itself
//! on drawn photos (the model file is in `assets/models`).

use pdfcraft_geom::perspective::Point;

use crate::aligner::{look, read};
use crate::detect::{ALIGNER_OVER_UNSURE, CornerPick, CornerRule, Detection, Finder, LookOrder, QuadSource, detect_full, detect_with, with_second_network};
use crate::models::{ALIGNER, ModelState, state};
use crate::tests_detect::photo;
use crate::Photo;

const CELLS: usize = 128;

/// Four maps, each with a round blob of `peak` at the given cell.
fn maps(at: [(usize, usize); 4], peak: f32) -> Vec<f32> {
    let mut heat = vec![0f32; 4 * CELLS * CELLS];
    for (k, (cx, cy)) in at.into_iter().enumerate() {
        for y in 0..CELLS {
            for x in 0..CELLS {
                let d = ((x as f32 - cx as f32).powi(2) + (y as f32 - cy as f32).powi(2)).sqrt();
                heat[k * CELLS * CELLS + y * CELLS + x] = (peak - 0.15 * d).max(0.0);
            }
        }
    }
    heat
}

fn largest_off(found: &[Point; 4], truth: [Point; 4], w: u32, h: u32) -> f64 {
    (0..4).map(|i| (found[i][0] - truth[i][0]).hypot(found[i][1] - truth[i][1])).fold(0.0, f64::max) / f64::from(w).hypot(f64::from(h))
}

#[test]
fn each_map_gives_the_centre_of_its_patch_in_photo_pixels() {
    let heat = maps([(20, 10), (100, 12), (110, 120), (15, 115)], 0.9);
    let found = read(&heat, 1280, 640).unwrap();
    // cell centres: (c + 0.5) / 128 of the photo's side
    let want = [[205.0, 52.5], [1005.0, 62.5], [1105.0, 602.5], [155.0, 577.5]];
    for (got, want) in found.corners.iter().zip(want) {
        assert!((got[0] - want[0]).abs() < 0.5 && (got[1] - want[1]).abs() < 0.5, "{got:?} {want:?}");
    }
    assert!((found.peak - 0.9).abs() < 1e-6);
    // a map with no value over 0.3 is no corner
    assert!(read(&maps([(20, 10), (100, 12), (110, 120), (15, 115)], 0.25), 1280, 640).is_none());
    // a weaker patch elsewhere in a map does not pull the corner
    let mut two = heat.clone();
    for y in 60..64 {
        for x in 60..64 {
            two[y * CELLS + x] = 0.6;
        }
    }
    assert_eq!(read(&two, 1280, 640).unwrap().corners[0], found.corners[0]);
}

#[test]
fn the_network_finds_a_drawn_sheet() {
    assert_eq!(state(ALIGNER), ModelState::Ready);
    let (w, h) = (1200u32, 1600u32);
    let truth = [[230.0, 260.0], [960.0, 300.0], [1010.0, 1330.0], [190.0, 1290.0]];
    let found = look(&photo(w, h, truth)).unwrap();
    assert!(found.peak > 0.5, "{found:?}");
    assert!(largest_off(&found.corners, truth, w, h) < 0.02, "{found:?}");
}

#[test]
fn the_second_network_answers_only_when_the_first_is_not_sure() {
    let (w, h) = (1200u32, 1600u32);
    let truth = [[230.0, 260.0], [960.0, 300.0], [1010.0, 1330.0], [190.0, 1290.0]];
    let shot = photo(w, h, truth);
    // the first network is sure of this sheet: its answer stands, and the default finder gives it
    let first = detect_full(&shot, Finder::Network, CornerRule::Sheet, LookOrder::Fixed, false);
    assert!(first.source == QuadSource::Model && first.confidence >= 0.7, "{first:?}");
    assert_eq!(with_second_network(&shot, first), first);
    assert_eq!(detect_with(&shot, Finder::Network), first);
    // had it found nothing, the second network's page is taken
    let nothing = Detection { quad: None, confidence: 0.2, source: QuadSource::None, pick: CornerPick::None, skew: 0.0, ..first };
    let second = with_second_network(&shot, nothing);
    assert_eq!((second.source, second.passes), (QuadSource::Aligner, first.passes + 1));
    assert!(largest_off(&second.quad.unwrap().0, truth, w, h) < 0.02, "{second:?}");
    // and over an unsure page of its own only when it is surer than ALIGNER_OVER_UNSURE
    let unsure = Detection { confidence: 0.5, ..first };
    let over = with_second_network(&shot, unsure);
    assert!(over == unsure || (over.source == QuadSource::Aligner && over.confidence >= ALIGNER_OVER_UNSURE), "{over:?}");
    // the line detector's page is never second-guessed
    let lines = Detection { source: QuadSource::Lines, confidence: 0.5, ..first };
    assert_eq!(with_second_network(&shot, lines), lines);
}
