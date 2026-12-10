package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import io.github.artcraftandroid.pdfcraft.R;

/** Localized labels for stable camera mode, filter and toolbar identifiers. */
final class ScanCaption {
  private ScanCaption() {}

  static String label(Context context, String token) {
    switch (token) {
      case "Add": return context.getString(R.string.scan_caption_add);
      case "All": return context.getString(R.string.scan_caption_all);
      case "Apply to All Pages": return context.getString(R.string.scan_caption_apply_to_all_pages);
      case "Auto Detect": return context.getString(R.string.scan_caption_auto_detect);
      case "B&W": return context.getString(R.string.scan_caption_b_w);
      case "Back": return context.getString(R.string.scan_caption_back);
      case "Batch": return context.getString(R.string.scan_caption_batch);
      case "Book": return context.getString(R.string.scan_caption_book);
      case "Brightness": return context.getString(R.string.scan_caption_brightness);
      case "Camera": return context.getString(R.string.scan_caption_camera);
      case "Certificate": return context.getString(R.string.scan_caption_certificate);
      case "Compare": return context.getString(R.string.scan_caption_compare);
      case "Complete": return context.getString(R.string.scan_caption_complete);
      case "Contrast": return context.getString(R.string.scan_caption_contrast);
      case "Crop": return context.getString(R.string.scan_caption_crop);
      case "Details": return context.getString(R.string.scan_caption_details);
      case "Done": return context.getString(R.string.scan_caption_done);
      case "Eco": return context.getString(R.string.scan_caption_eco);
      case "Remove Watermark": return context.getString(R.string.scan_caption_remove_watermark);
      case "Page Title": return context.getString(R.string.scan_caption_page_title);
      case "Edit Text": return context.getString(R.string.scan_caption_edit_text);
      case "Images": return context.getString(R.string.scan_caption_tab_images);
      case "Page": return context.getString(R.string.scan_caption_tab_page);
      case "Enhance": return context.getString(R.string.scan_caption_enhance_alt);
      case "Extract Text": return context.getString(R.string.scan_caption_extract_text);
      case "Files": return context.getString(R.string.scan_caption_files);
      case "Filter": return context.getString(R.string.scan_caption_filter);
      case "Grayscale": return context.getString(R.string.scan_caption_grayscale);
      case "Home": return context.getString(R.string.scan_caption_home);
      case "ID Cards": return context.getString(R.string.scan_caption_id_cards);
      case "Import Files": return context.getString(R.string.scan_caption_import_files);
      case "Import Images": return context.getString(R.string.scan_caption_import_images);
      case "Invert": return context.getString(R.string.scan_caption_invert);
      case "Left": return context.getString(R.string.scan_caption_left);
      case "Lighten": return context.getString(R.string.scan_caption_lighten);
      case "Color Boost": return context.getString(R.string.scan_caption_color_boost);
      case "Pro Scan": return context.getString(R.string.scan_caption_pro_scan);
      case "Markup": return context.getString(R.string.scan_caption_markup);
      case "Me": return context.getString(R.string.scan_caption_me);
      case "Modify": return context.getString(R.string.scan_caption_modify);
      case "More": return context.getString(R.string.scan_caption_more);
      case "Next": return context.getString(R.string.scan_caption_next);
      case "Remove Shadows": return context.getString(R.string.scan_caption_remove_shadows);
      case "OCR Language": return context.getString(R.string.scan_caption_ocr_language);
      case "Original": return context.getString(R.string.scan_caption_original);
      case "PDF Tools": return context.getString(R.string.scan_caption_pdf_tools);
      case "Read Text": return context.getString(R.string.scan_caption_read_text_alt);
      case "Reset": return context.getString(R.string.scan_caption_reset);
      case "Retake": return context.getString(R.string.scan_caption_retake);
      case "Right": return context.getString(R.string.scan_caption_right);
      case "Rotate page": return context.getString(R.string.scan_caption_rotate_page);
      case "Scan": return context.getString(R.string.scan_caption_scan);
      case "Share": return context.getString(R.string.scan_caption_share);
      case "Sign": return context.getString(R.string.scan_caption_sign);
      case "Single": return context.getString(R.string.scan_caption_single);
      case "Slides": return context.getString(R.string.scan_caption_slides);
      case "Smart Scan": return context.getString(R.string.scan_caption_smart_scan);
      case "Tools": return context.getString(R.string.scan_caption_tools);
      case "Whiteboard": return context.getString(R.string.scan_caption_whiteboard);
      default: return token;
    }
  }
}
