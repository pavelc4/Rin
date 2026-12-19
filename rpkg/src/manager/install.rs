use crate::core::extract::extract_deb;
use crate::core::index::PackageIndex;
use crate::core::resolver::Resolver;
use crate::core::types::{InstalledPackage, PackageInfo};
use crate::manager::download::{
    download_packages_parallel, DownloadSpec, MAX_PARALLEL_DOWNLOADS,
};
use crate::manager::PackageManager;
use colored::Colorize;
use std::collections::HashSet;
use std::io::Write;

impl PackageManager {
    pub fn install(&mut self, package_names: &[String], force: bool) -> anyhow::Result<()> {
        self.install_with_jobs(package_names, force, MAX_PARALLEL_DOWNLOADS)
    }

    pub fn install_with_jobs(
        &mut self,
        package_names: &[String],
        force: bool,
        jobs: usize,
    ) -> anyhow::Result<()> {
        println!("{}", ":: Resolving dependencies...".blue().bold());

        let index = PackageIndex::from_cache(&self.index_path()).map_err(|e| {
            anyhow::anyhow!(
                "Failed to read package index. Did you run sync? Error: {}",
                e
            )
        })?;

        let installed_set: HashSet<String> = if force {
            HashSet::new()
        } else {
            self.installed.keys().cloned().collect()
        };
        let resolver = Resolver::new(&index, installed_set);

        let mut to_install: Vec<&PackageInfo> = Vec::new();
        for package_name in package_names {
            let reqs = resolver.resolve(package_name)?;
            for req in reqs {
                if !to_install.iter().any(|p| p.name == req.name) {
                    to_install.push(req);
                }
            }
        }

        if to_install.is_empty() {
            println!(" there is nothing to do");
            return Ok(());
        }

        let mut pkg_strings = Vec::new();
        let mut total_download_size: u64 = 0;
        let mut total_installed_size: u64 = 0;

        for pkg in &to_install {
            pkg_strings.push(format!("{}-{}", pkg.name, pkg.version));
            total_download_size += pkg.size;
            total_installed_size += pkg.installed_size;
        }

        println!(
            "\nPackages ({})  {}",
            to_install.len(),
            pkg_strings.join("  ")
        );
        println!(
            "\nTotal Download Size:   {:.2} MiB",
            total_download_size as f64 / 1048576.0
        );
        println!(
            "Total Installed Size:  {:.2} MiB",
            total_installed_size as f64 / 1048576.0
        );

        print!("\n{} ", ":: Proceed with installation? [Y/n]".blue().bold());
        std::io::stdout().flush().unwrap();
        let mut input = String::new();
        std::io::stdin().read_line(&mut input)?;
        if input.trim().eq_ignore_ascii_case("n") {
            return Ok(());
        }

        println!("{}", ":: Retrieving packages...".blue().bold());

        let cache_dir = self.prefix.join("var/cache/rpkg");
        let specs: Vec<DownloadSpec<'_>> = to_install
            .iter()
            .map(|pkg| DownloadSpec {
                url: format!("{}/{}", self.repo.url, pkg.filename),
                dest: cache_dir.join(format!("{}-{}.deb", pkg.name, pkg.version)),
                label: format!("{}-{}", pkg.name, pkg.version),
                total_size: pkg.size,
                sha256: pkg.sha256.as_str(),
            })
            .collect();
        download_packages_parallel(&specs, jobs.max(1), false)?;

        println!("{}", ":: Executing package hooks...".blue().bold());
        for (i, pkg) in to_install.iter().enumerate() {
            print!(
                "({}/{}) installing {}... ",
                i + 1,
                to_install.len(),
                pkg.name
            );
            std::io::stdout().flush().unwrap();

            let extracted = std::fs::File::open(&specs[i].dest)
                .map_err(anyhow::Error::from)
                .and_then(|file| extract_deb(file, &self.prefix));
            let _ = std::fs::remove_file(&specs[i].dest);
            let installed_files = extracted?;

            let is_explicit = package_names.contains(&pkg.name);
            let installed_pkg = InstalledPackage {
                info: (*pkg).clone(),
                files: installed_files,
                install_time: std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)?
                    .as_secs(),
                explicit: is_explicit,
                required_by: vec![],
            };

            self.installed.insert(installed_pkg.info.name.clone(), installed_pkg);
            self.save_database()?;
            println!("DONE");
        }

        println!(
            "\n{} Successfully installed {} packages.",
            "::".blue().bold(),
            to_install.len()
        );
        Ok(())
    }
}
