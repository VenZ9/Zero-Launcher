package net.kdt.pojavlaunch.fragments;

import android.app.AlertDialog;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.extensions.ZeroExtensionDialogHelper;
import net.kdt.pojavlaunch.zero.extensions.ZeroExtensionModels;
import net.kdt.pojavlaunch.zero.extensions.ZeroExtensionManager;
import net.kdt.pojavlaunch.zero.extensions.ZexPackageService;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Dedicated declarative extension library and creator. */
public final class ExtensionsTabFragment extends Fragment implements ZeroExtensionDialogHelper.InstallHost {
    public static final String TAG = "ExtensionsTabFragment";
    private ActivityResultLauncher<String[]> mPackagePicker;
    private ActivityResultLauncher<String> mImagePicker;
    private LinearLayout mCards;
    private EditText mName, mDescription;
    private byte[] mAvatar, mBanner;
    private int mPendingImage;

    public ExtensionsTabFragment() { super(); }

    @Override public void onCreate(@Nullable android.os.Bundle state) {
        super.onCreate(state);
        mPackagePicker = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) ZeroExtensionDialogHelper.handlePickedZexUri(requireContext(), uri);
        });
        mImagePicker = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (uri != null) readImage(uri, mPendingImage);
        });
    }

    @Nullable @Override public View onCreateView(@NonNull android.view.LayoutInflater inflater,
            @Nullable android.view.ViewGroup container, @Nullable android.os.Bundle state) {
        LinearLayout page = new LinearLayout(requireContext()); page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(18), dp(22), dp(12)); page.setBackgroundColor(color(R.color.zero_bg));
        LinearLayout header = new LinearLayout(requireContext()); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Extensions", 25, 0xFFFFFFFF); header.addView(title, new LinearLayout.LayoutParams(0,-2,1));
        Button create = new Button(requireContext()); create.setText("Create"); header.addView(create);
        Button install = new Button(requireContext()); install.setText("Install .zex"); header.addView(install);
        page.addView(header); create.setOnClickListener(v -> showCreateDialog());
        install.setOnClickListener(v -> onRequestPickZexPackage());
        ScrollView scroll = new ScrollView(requireContext()); mCards = new LinearLayout(requireContext());
        mCards.setOrientation(LinearLayout.VERTICAL); scroll.addView(mCards);
        page.addView(scroll, new LinearLayout.LayoutParams(-1,0,1)); populateCards(); return page;
    }

    private void populateCards() {
        if (mCards == null) return;
        mCards.removeAllViews();
        ZeroExtensionManager manager = ZeroExtensionDialogHelper.getManager(requireContext());
        for (ZeroExtensionModels.InstalledExtension item : manager.listInstalledExtensions()) addCard(item);
        if (mCards.getChildCount() == 0) {
            TextView empty = text("No extensions installed yet. Create a declarative pack or install a trusted .zex archive.",14,0xFFA0A5B0);
            empty.setPadding(dp(12), dp(28), dp(12), dp(28)); mCards.addView(empty);
        }
    }

    private void addCard(ZeroExtensionModels.InstalledExtension item) {
        LinearLayout card = new LinearLayout(requireContext()); card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable surface = new GradientDrawable(); surface.setColor(0xFF18181B); surface.setCornerRadius(dp(16));
        surface.setStroke(dp(1),0xFF303036); card.setBackground(surface);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1,-2); cp.topMargin=dp(12); mCards.addView(card,cp);
        FrameLayout bannerSlot = new FrameLayout(requireContext()); bannerSlot.setBackgroundColor(0xFF27202F);
        card.addView(bannerSlot,new LinearLayout.LayoutParams(-1,dp(90)));
        ZeroExtensionModels.CardPresentation presentation = item.manifest.cardPresentation;
        File base = new File(new File(new File(ZeroStorageRoots.fromContext(requireContext()).extensionsInstalledDir(), item.extensionId),item.activeVersion),"");
        if(presentation != null && presentation.bannerPath != null) setImage(bannerSlot, new File(base,presentation.bannerPath), true);
        if(presentation != null && presentation.avatarPath != null) {
            File avatarFile = new File(base, presentation.avatarPath);
            if (avatarFile.isFile()) {
                ImageView avatar = new ImageView(requireContext()); avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                avatar.setImageBitmap(BitmapFactory.decodeFile(avatarFile.getAbsolutePath()));
                GradientDrawable circle = new GradientDrawable(); circle.setShape(GradientDrawable.OVAL);
                circle.setColor(0xFF18181B); circle.setStroke(dp(2), 0xFF7C3AED); avatar.setBackground(circle);
                FrameLayout.LayoutParams avatarParams = new FrameLayout.LayoutParams(dp(56),dp(56),Gravity.BOTTOM|Gravity.START);
                avatarParams.leftMargin=dp(14); avatarParams.bottomMargin=-dp(18); avatar.setClipToOutline(true);
                bannerSlot.addView(avatar,avatarParams);
            }
        } else {
            TextView initial=text(item.manifest.name.substring(0,1).toUpperCase(java.util.Locale.ROOT),22,0xFFFFFFFF);
            initial.setGravity(Gravity.CENTER); GradientDrawable circle=new GradientDrawable();circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0xFF31233F);circle.setStroke(dp(2),0xFF7C3AED);initial.setBackground(circle);
            FrameLayout.LayoutParams avatarParams=new FrameLayout.LayoutParams(dp(56),dp(56),Gravity.BOTTOM|Gravity.START);
            avatarParams.leftMargin=dp(14);avatarParams.bottomMargin=-dp(18);bannerSlot.addView(initial,avatarParams);
        }
        TextView bodyName=text(item.manifest.name,18,0xFFFFFFFF); bodyName.setPadding(dp(16),dp(12),dp(16),0); card.addView(bodyName);
        TextView description=text(item.manifest.description == null ? "Declarative extension" : item.manifest.description,13,0xFFA0A5B0);
        description.setPadding(dp(16),dp(4),dp(16),0); card.addView(description);
        TextView meta=text(item.activeVersion+" · "+item.state+" · "+item.trustStatus,11,0xFFA78BFA);
        meta.setPadding(dp(16),dp(6),dp(16),0); card.addView(meta);
        Button action=new Button(requireContext()); action.setText("Manage / Install");
        LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(-2,-2); ap.setMargins(dp(12),dp(6),dp(12),dp(10)); card.addView(action,ap);
        action.setOnClickListener(v -> ZeroExtensionDialogHelper.showExtensionsHub(requireContext(), this));
    }

    private void setImage(FrameLayout slot, File image, boolean banner) {
        if (!image.isFile()) return;
        ImageView view = new ImageView(requireContext()); view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImageBitmap(BitmapFactory.decodeFile(image.getAbsolutePath())); slot.addView(view,new FrameLayout.LayoutParams(-1,-1));
    }

    private void showCreateDialog() {
        LinearLayout form=new LinearLayout(requireContext()); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18),dp(8),dp(18),0);
        mName=new EditText(requireContext()); mName.setHint("Extension name"); form.addView(mName);
        mDescription=new EditText(requireContext()); mDescription.setHint("Description"); mDescription.setMinLines(2); form.addView(mDescription);
        LinearLayout media=new LinearLayout(requireContext());
        Button avatar=new Button(requireContext()); avatar.setText("Upload avatar"); media.addView(avatar);
        Button banner=new Button(requireContext()); banner.setText("Upload banner"); media.addView(banner); form.addView(media);
        avatar.setOnClickListener(v->{mPendingImage=1;mImagePicker.launch("image/*");});
        banner.setOnClickListener(v->{mPendingImage=2;mImagePicker.launch("image/*");});
        Button preview=new Button(requireContext()); preview.setText("Preview card"); form.addView(preview);
        preview.setOnClickListener(v->showPreview());
        new AlertDialog.Builder(requireContext()).setTitle("Create declarative extension").setView(form)
                .setPositiveButton("Save & Install",(d,w)->createPackage())
                .setNegativeButton("Cancel",null).show();
    }

    private void showPreview() {
        String name=mName.getText().toString().trim(); if(name.isEmpty()) name="Extension name";
        String description=mDescription.getText().toString().trim(); if(description.isEmpty()) description="Description preview";
        new AlertDialog.Builder(requireContext()).setTitle(name).setMessage("[Optional banner preview]\n\n"+name+"\n"+description+"\n\nAvatar: "+(mAvatar==null?name.substring(0,1).toUpperCase():"uploaded image"))
                .setPositiveButton("Looks good",null).show();
    }

    private void createPackage() {
        String name=mName.getText().toString().trim(); String description=mDescription.getText().toString().trim();
        if(name.isEmpty()){Toast.makeText(requireContext(),"Enter an extension name",Toast.LENGTH_SHORT).show();return;}
        final android.content.Context context=requireContext();
        final ZeroExtensionManager manager=ZeroExtensionDialogHelper.getManager(context);
        final byte[] avatarBytes=mAvatar, bannerBytes=mBanner;
        PojavApplication.sExecutorService.execute(()->{
            String id="local."+UUID.randomUUID().toString().replace("-","").substring(0,16);
            ZeroExtensionModels.ZexManifest manifest=new ZeroExtensionModels.ZexManifest();
            manifest.extensionId=id; manifest.name=name; manifest.description=description; manifest.developer="Local creator";
            manifest.version="1.0.0"; manifest.type=ExtensionContracts.ExtensionType.DECLARATIVE_CONFIG;
            manifest.entrypoint="config/preset.json"; manifest.minLauncherVersionCode=BuildConfig.VERSION_CODE;
            ZeroExtensionModels.CardPresentation card=new ZeroExtensionModels.CardPresentation();
            Map<String,byte[]> assets=new LinkedHashMap<>(); assets.put(manifest.entrypoint,"{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if(avatarBytes!=null){card.avatarPath="media/avatar.png";assets.put(card.avatarPath,avatarBytes);}
            if(bannerBytes!=null){card.bannerPath="media/banner.png";assets.put(card.bannerPath,bannerBytes);}
            manifest.cardPresentation=card;
            File target=new File(context.getFilesDir(),"created_extensions/"+id+".zex");
            net.kdt.pojavlaunch.zero.core.ZeroResult<Void> built=ZexPackageService.buildPackage(manifest,assets,target);
            net.kdt.pojavlaunch.zero.core.ZeroResult<ZeroExtensionModels.InstalledExtension> installed=built.isSuccess()
                    ?manager.installFromLocalArchive(target)
                    :net.kdt.pojavlaunch.zero.core.ZeroResult.fail(built.getError());
            Tools.runOnUiThread(()->{if(!isAdded())return;if(installed.isSuccess()){Toast.makeText(context,"Created and installed "+name,Toast.LENGTH_SHORT).show();populateCards();}
                else Toast.makeText(context,installed.getError().toString(),Toast.LENGTH_LONG).show();});
        });
    }

    private void readImage(Uri uri,int target){
        try(InputStream in=requireContext().getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            if(in==null)throw new java.io.IOException("Unable to read image"); byte[] buffer=new byte[4096];int count;int total=0;
            while((count=in.read(buffer))!=-1){total+=count;if(total>4*1024*1024)throw new java.io.IOException("Image exceeds 4 MB limit");out.write(buffer,0,count);}
            if(target==1)mAvatar=out.toByteArray(); else mBanner=out.toByteArray();
            Toast.makeText(requireContext(),target==1?"Avatar selected":"Banner selected",Toast.LENGTH_SHORT).show();
        }catch(Exception ex){Toast.makeText(requireContext(),"Image selection failed: "+ex.getMessage(),Toast.LENGTH_LONG).show();}
    }

    private int dp(int value){return(int)(value*getResources().getDisplayMetrics().density+0.5f);}
    private int color(int id){return getResources().getColor(id);}
    private TextView text(String value,int size,int color){TextView v=new TextView(requireContext());v.setText(value);v.setTextSize(size);v.setTextColor(color);return v;}
    @Override public void onRequestPickZexPackage(){mPackagePicker.launch(new String[]{"*/*"});}
}
